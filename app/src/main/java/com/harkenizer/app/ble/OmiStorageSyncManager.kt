package com.harkenizer.app.ble

import android.content.Context
import android.util.Log
import com.harkenizer.app.data.OmiDatabase
import com.harkenizer.app.data.SettingsRepository
import com.harkenizer.app.data.SummaryStatus
import com.harkenizer.app.data.TranscriptEntity
import com.harkenizer.app.data.TranscriptSource
import com.harkenizer.app.stt.AlwaysOnTranscriber
import com.harkenizer.app.stt.HighAccuracySttManager
import com.harkenizer.app.stt.OfflineSttAudioUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Manages offline audio inventory, streaming BLE download, zero-OOM WAV persistence,
 * local-only on-device transcription, and safe post-save custody clearing across all
 * three BasedHardware Omi storage protocols (Ring Buffer, Multi-File, Legacy SD).
 */
class OmiStorageSyncManager(
    private val context: Context,
    private val bleManager: OmiBleManager,
    private val settingsRepository: SettingsRepository,
    private val database: OmiDatabase,
    private val highAccuracyStt: HighAccuracySttManager,
    private val transcriber: AlwaysOnTranscriber
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val recordingsDir = File(context.filesDir, "recordings").apply { mkdirs() }
    private val syncMutex = Mutex()

    @Volatile
    private var cancelRequested = false
    private var lastRingInfo: RingInfo? = null
    private var activeDownloadJob: Job? = null

    private val _overview = MutableStateFlow(PendantStorageOverview())
    val overview: StateFlow<PendantStorageOverview> = _overview.asStateFlow()

    init {
        // Hydrate last sync timestamp from settings when starting up
        scope.launch {
            val savedLastSync = runCatching { settingsRepository.getSettings().lastPendantSyncMs }.getOrDefault(0L)
            if (savedLastSync > 0L) {
                _overview.update { it.copy(lastSyncMs = savedLastSync) }
            }
        }
    }

    fun resetOnDisconnect() {
        cancelRequested = true
        lastRingInfo = null
        _overview.update {
            it.copy(
                supported = false,
                isScanningStorage = false,
                isSyncing = false,
                activeSyncRecordingId = null,
                activeSyncStage = null,
                overallProgress = 0f,
                transferBytesPerSec = 0f,
                etaSeconds = 0,
                recordings = emptyList(),
                errorMessage = null
            )
        }
    }

    /**
     * Queries the connected pendant's storage service, detects its protocol variant, and
     * builds a metadata-rich list of stored recordings (size, timestamps, duration, packets, codec).
     */
    suspend fun refreshInventory(): PendantStorageOverview = withContext(Dispatchers.IO) {
        if (!syncMutex.tryLock()) {
            return@withContext _overview.value
        }
        try {
            if (!isPendantConnectedWithStorage()) {
                val updated = _overview.value.copy(
                    supported = false,
                    isScanningStorage = false,
                    firmwareRevision = bleManager.firmwareRevision.value,
                    hardwareRevision = bleManager.hardwareRevision.value,
                    recordings = emptyList(),
                    errorMessage = null
                )
                _overview.value = updated
                return@withContext updated
            }

            _overview.update {
                it.copy(
                    supported = true,
                    isScanningStorage = true,
                    errorMessage = null,
                    firmwareRevision = bleManager.firmwareRevision.value,
                    hardwareRevision = bleManager.hardwareRevision.value
                )
            }

            val statusBytes = bleManager.readStorageControlCharacteristic(timeoutMs = 5_000L)
            var protocol = OmiStorageProtocol.detectProtocolForFirmware(bleManager.firmwareRevision.value)
            val codec = bleManager.activeCodec.value

            // Auto-detect protocol when firmware revision isn't exposed or unparseable
            var probedRingInfo: RingInfo? = null
            if (protocol == OmiStorageProtocolType.UNKNOWN) {
                probedRingInfo = requestRingInfo(timeoutMs = 2_200L)
                protocol = when {
                    probedRingInfo != null -> OmiStorageProtocolType.RING_BUFFER
                    statusBytes != null && OmiStorageProtocol.parseMultiFileStats(statusBytes) != null ->
                        OmiStorageProtocolType.MULTI_FILE
                    else -> OmiStorageProtocolType.LEGACY_SDCARD
                }
            }

            val nowMs = System.currentTimeMillis()
            val lastSyncMs = settingsRepository.getSettings().lastPendantSyncMs

            val refreshed = when (protocol) {
                OmiStorageProtocolType.RING_BUFFER -> buildRingOverview(statusBytes, probedRingInfo, codec, nowMs, lastSyncMs)
                OmiStorageProtocolType.MULTI_FILE -> buildMultiFileOverview(statusBytes, codec, nowMs, lastSyncMs)
                else -> buildLegacyOverview(statusBytes, codec, nowMs, lastSyncMs)
            }

            _overview.value = refreshed
            refreshed
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed refreshing pendant storage inventory", e)
            val errOverview = _overview.value.copy(
                isScanningStorage = false,
                errorMessage = "Unable to read pendant storage: ${e.message}"
            )
            _overview.value = errOverview
            errOverview
        } finally {
            syncMutex.unlock()
        }
    }

    private suspend fun buildRingOverview(
        statusBytes: ByteArray?,
        preloadedInfo: RingInfo?,
        codec: OmiAudioCodec,
        nowMs: Long,
        lastSyncMs: Long
    ): PendantStorageOverview {
        val status = statusBytes?.let { OmiStorageProtocol.parseRingStatus(it) }
        val info = preloadedInfo ?: requestRingInfo(timeoutMs = 3_500L)
        lastRingInfo = info

        val unreadPackets = info?.unreadPackets ?: status?.unreadPackets ?: 0L
        val recordSize = (info?.packetSize?.takeIf { it > 4 } ?: OmiStorageProtocol.RING_RECORD_SIZE)
        val totalUsedBytes = info?.usedBytes ?: status?.usedBytes ?: (unreadPackets * recordSize)
        val capacityBytes = info?.capacityBytes?.takeIf { it > 0L }
            ?: status?.let { it.usedBytes + it.freeBytes }?.takeIf { it > 0L }
        val freeBytes = status?.freeBytes ?: capacityBytes?.let { (it - totalUsedBytes).coerceAtLeast(0L) }
        val droppedPackets = info?.droppedPackets ?: 0L
        val rtcValid = status?.rtcValid ?: false

        val recordings = if (unreadPackets > 0L && info != null) {
            buildRingSlices(info, recordSize, codec, rtcValid)
        } else if (unreadPackets > 0L) {
            listOf(
                PendantStoredRecording(
                    id = "ring_0_${unreadPackets}",
                    displayName = "Stored Ring Audio",
                    protocol = OmiStorageProtocolType.RING_BUFFER,
                    startSeq = 0L,
                    endSeq = unreadPackets,
                    sizeBytes = totalUsedBytes,
                    packetCount = unreadPackets.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                    estimatedDurationSeconds = OmiStorageProtocol.estimateDurationSeconds(
                        sizeBytes = totalUsedBytes,
                        codec = codec,
                        protocol = OmiStorageProtocolType.RING_BUFFER,
                        packetCount = unreadPackets.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                    ),
                    codec = codec,
                    rtcValid = rtcValid,
                    droppedPackets = droppedPackets
                )
            )
        } else {
            emptyList()
        }

        return PendantStorageOverview(
            supported = true,
            protocol = OmiStorageProtocolType.RING_BUFFER,
            firmwareRevision = bleManager.firmwareRevision.value,
            hardwareRevision = bleManager.hardwareRevision.value,
            totalUsedBytes = totalUsedBytes,
            freeBytes = freeBytes,
            capacityBytes = capacityBytes,
            unreadPacketCount = unreadPackets,
            droppedPackets = droppedPackets,
            rtcValid = rtcValid,
            lastRefreshedMs = nowMs,
            isScanningStorage = false,
            lastSyncMs = lastSyncMs,
            lastSyncSummary = _overview.value.lastSyncSummary,
            recordings = recordings
        )
    }

    private suspend fun buildRingSlices(
        info: RingInfo,
        recordSize: Int,
        codec: OmiAudioCodec,
        rtcValid: Boolean
    ): List<PendantStoredRecording> {
        val totalPackets = info.unreadPackets
        if (totalPackets <= 0L) return emptyList()

        // Single clean entry for typical sessions (<= ~20 min), or up to 6 slices for large backlogs
        val sliceCount = when {
            totalPackets <= SINGLE_RING_SLICE_MAX_PACKETS -> 1
            else -> ((totalPackets + DEFAULT_RING_SLICE_PACKETS - 1) / DEFAULT_RING_SLICE_PACKETS)
                .coerceIn(2L, MAX_RING_SLICES.toLong())
                .toInt()
        }

        val packetsPerSlice = (totalPackets + sliceCount - 1) / sliceCount
        val list = mutableListOf<PendantStoredRecording>()
        for (i in 0 until sliceCount) {
            val sliceStart = info.readSeq + i * packetsPerSlice
            val sliceEnd = (sliceStart + packetsPerSlice).coerceAtMost(info.writeSeq)
            val slicePackets = (sliceEnd - sliceStart).coerceAtLeast(0L)
            if (slicePackets <= 0L) continue

            val startTsMs = peekRingPacketTimestampMs(sliceStart, recordSize)
            val endTsMs = if (slicePackets > 1L) {
                peekRingPacketTimestampMs(sliceEnd - 1L, recordSize)
            } else {
                startTsMs
            }

            val sizeBytes = slicePackets * recordSize.toLong()
            val pktCountInt = slicePackets.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            val label = if (sliceCount == 1) {
                "Stored Audio Backlog"
            } else {
                "Audio Chunk ${i + 1} of $sliceCount"
            }
            list.add(
                PendantStoredRecording(
                    id = "ring_${sliceStart}_$sliceEnd",
                    displayName = label,
                    protocol = OmiStorageProtocolType.RING_BUFFER,
                    fileIndex = i,
                    startSeq = sliceStart,
                    endSeq = sliceEnd,
                    sizeBytes = sizeBytes,
                    packetCount = pktCountInt,
                    timestampMs = startTsMs,
                    endTimestampMs = endTsMs,
                    estimatedDurationSeconds = OmiStorageProtocol.estimateDurationSeconds(
                        sizeBytes = sizeBytes,
                        codec = codec,
                        protocol = OmiStorageProtocolType.RING_BUFFER,
                        packetCount = pktCountInt
                    ),
                    codec = codec,
                    rtcValid = rtcValid || startTsMs != null,
                    droppedPackets = if (i == 0) info.droppedPackets else 0L
                )
            )
        }
        return list
    }

    private suspend fun buildMultiFileOverview(
        statusBytes: ByteArray?,
        codec: OmiAudioCodec,
        nowMs: Long,
        lastSyncMs: Long
    ): PendantStorageOverview {
        val stats = statusBytes?.let { OmiStorageProtocol.parseMultiFileStats(it) }
        bleManager.writeStorageCommand(OmiStorageProtocol.encodeStopSyncCommand())
        delay(120L)

        var files = requestMultiFileList(timeoutMs = 5_000L)
        if (files.isEmpty() && (stats?.fileCount ?: 0) > 0) {
            delay(600L)
            files = requestMultiFileList(timeoutMs = 5_000L)
        }

        val totalUsed = stats?.totalUsedBytes ?: files.sumOf { it.sizeBytes }
        val anyValidRtc = files.any { OmiStorageProtocol.isPlausibleEpochSeconds(it.timestampSec) }

        val recordings = files.mapIndexed { idx, entry ->
            val validTsMs = entry.timestampSec
                .takeIf { OmiStorageProtocol.isPlausibleEpochSeconds(it) }
                ?.times(1000L)
            PendantStoredRecording(
                id = "mf_${entry.index}_${entry.timestampSec}_${entry.sizeBytes}",
                displayName = "Recording #${idx + 1}",
                protocol = OmiStorageProtocolType.MULTI_FILE,
                fileIndex = entry.index,
                sizeBytes = entry.sizeBytes,
                timestampMs = validTsMs,
                estimatedDurationSeconds = OmiStorageProtocol.estimateDurationSeconds(
                    sizeBytes = entry.sizeBytes,
                    codec = codec,
                    protocol = OmiStorageProtocolType.MULTI_FILE
                ),
                codec = codec,
                rtcValid = validTsMs != null
            )
        }

        return PendantStorageOverview(
            supported = true,
            protocol = OmiStorageProtocolType.MULTI_FILE,
            firmwareRevision = bleManager.firmwareRevision.value,
            hardwareRevision = bleManager.hardwareRevision.value,
            totalUsedBytes = totalUsed,
            rtcValid = anyValidRtc,
            lastRefreshedMs = nowMs,
            isScanningStorage = false,
            lastSyncMs = lastSyncMs,
            lastSyncSummary = _overview.value.lastSyncSummary,
            recordings = recordings
        )
    }

    private fun buildLegacyOverview(
        statusBytes: ByteArray?,
        codec: OmiAudioCodec,
        nowMs: Long,
        lastSyncMs: Long
    ): PendantStorageOverview {
        val values = statusBytes?.let { OmiStorageProtocol.parseLegacyStorageList(it) }.orEmpty()
        val totalBytes = values.getOrNull(0) ?: 0L
        val currentOffset = values.getOrNull(1)?.coerceIn(0L, totalBytes) ?: 0L
        val rawStartEpoch = values.getOrNull(2)
        val startTsMs = rawStartEpoch
            ?.takeIf { OmiStorageProtocol.isPlausibleEpochSeconds(it) }
            ?.times(1000L)
        val remainingBytes = (totalBytes - currentOffset).coerceAtLeast(0L)

        val recordings = if (remainingBytes > 0L) {
            listOf(
                PendantStoredRecording(
                    id = "legacy_1_${totalBytes}_$currentOffset",
                    displayName = "SD Card Recording",
                    protocol = OmiStorageProtocolType.LEGACY_SDCARD,
                    fileIndex = 1,
                    sizeBytes = totalBytes,
                    offsetBytes = currentOffset,
                    timestampMs = startTsMs,
                    estimatedDurationSeconds = OmiStorageProtocol.estimateDurationSeconds(
                        sizeBytes = remainingBytes,
                        codec = codec,
                        protocol = OmiStorageProtocolType.LEGACY_SDCARD
                    ),
                    codec = codec,
                    rtcValid = startTsMs != null
                )
            )
        } else {
            emptyList()
        }

        return PendantStorageOverview(
            supported = true,
            protocol = OmiStorageProtocolType.LEGACY_SDCARD,
            firmwareRevision = bleManager.firmwareRevision.value,
            hardwareRevision = bleManager.hardwareRevision.value,
            totalUsedBytes = remainingBytes,
            rtcValid = startTsMs != null,
            lastRefreshedMs = nowMs,
            isScanningStorage = false,
            lastSyncMs = lastSyncMs,
            lastSyncSummary = _overview.value.lastSyncSummary,
            recordings = recordings
        )
    }

    /**
     * Downloads and locally transcribes a single stored recording from the pendant.
     * Returns the number of Timeline transcript entries created.
     */
    suspend fun downloadAndTranscribeRecording(
        recordingId: String,
        clearOnPendantAfter: Boolean? = null
    ): Result<Int> = withContext(Dispatchers.IO) {
        val current = _overview.value.recordings.firstOrNull { it.id == recordingId }
            ?: return@withContext Result.failure(IllegalArgumentException("Recording not found on pendant"))
        syncRecordingList(listOf(current), clearOnPendantAfter)
    }

    /**
     * Downloads and locally transcribes every pending recording currently listed on the pendant.
     * Returns the total number of Timeline transcript entries created.
     */
    suspend fun syncAllPending(clearOnPendantAfter: Boolean? = null): Result<Int> = withContext(Dispatchers.IO) {
        val list = _overview.value.recordings.filter { it.state != PendantRecordingDownloadState.SYNCED }
        if (list.isEmpty()) {
            return@withContext Result.success(0)
        }
        syncRecordingList(list, clearOnPendantAfter)
    }

    private suspend fun syncRecordingList(
        targets: List<PendantStoredRecording>,
        clearOnPendantAfter: Boolean?
    ): Result<Int> {
        if (!syncMutex.tryLock()) {
            return Result.failure(IllegalStateException("A pendant sync is already in progress"))
        }
        cancelRequested = false
        var totalCreated = 0
        val shouldClear = clearOnPendantAfter ?: settingsRepository.getSettings().autoClearPendantAfterSync
        val totalBytesAll = targets.sumOf { (it.sizeBytes - it.offsetBytes).coerceAtLeast(1L) }.coerceAtLeast(1L)
        var completedBytesBefore = 0L

        try {
            if (!isPendantConnectedWithStorage()) {
                return Result.failure(IllegalStateException("Omi pendant storage is not connected"))
            }

            _overview.update { prev ->
                prev.copy(
                    isSyncing = true,
                    activeSyncStage = "Preparing download...",
                    overallProgress = 0f,
                    transferBytesPerSec = 0f,
                    etaSeconds = 0,
                    errorMessage = null,
                    recordings = prev.recordings.map { rec ->
                        if (targets.any { it.id == rec.id }) {
                            rec.copy(
                                state = PendantRecordingDownloadState.QUEUED,
                                progress = 0f,
                                bytesDownloaded = 0L,
                                errorMessage = null
                            )
                        } else rec
                    }
                )
            }

            for (recording in targets) {
                if (cancelRequested) break
                val targetRemainingBytes = (recording.sizeBytes - recording.offsetBytes).coerceAtLeast(1L)

                updateRecordingState(recording.id) {
                    it.copy(
                        state = PendantRecordingDownloadState.DOWNLOADING,
                        progress = 0f,
                        bytesDownloaded = 0L,
                        errorMessage = null
                    )
                }
                _overview.update { it.copy(activeSyncRecordingId = recording.id, activeSyncStage = "Downloading ${recording.displayName}...") }

                val downloadedSegments = when (recording.protocol) {
                    OmiStorageProtocolType.RING_BUFFER -> downloadRingSlice(
                        recording = recording,
                        completedBytesBefore = completedBytesBefore,
                        totalBytesAll = totalBytesAll
                    )
                    OmiStorageProtocolType.MULTI_FILE -> downloadMultiFileOrLegacy(
                        recording = recording,
                        isMultiFile = true,
                        completedBytesBefore = completedBytesBefore,
                        totalBytesAll = totalBytesAll
                    )
                    else -> downloadMultiFileOrLegacy(
                        recording = recording,
                        isMultiFile = false,
                        completedBytesBefore = completedBytesBefore,
                        totalBytesAll = totalBytesAll
                    )
                }

                if (cancelRequested) {
                    // Clean up partial unsaved WAVs only if not already saved to DB
                    downloadedSegments.forEach { runCatching { it.wavFile.delete() } }
                    updateRecordingState(recording.id) {
                        it.copy(state = PendantRecordingDownloadState.IDLE, progress = 0f, transferBytesPerSec = 0f)
                    }
                    break
                }

                if (downloadedSegments.isEmpty()) {
                    updateRecordingState(recording.id) {
                        it.copy(
                            state = PendantRecordingDownloadState.ERROR,
                            errorMessage = "No decodable audio received from pendant"
                        )
                    }
                    continue
                }

                // Local-only transcription phase
                updateRecordingState(recording.id) {
                    it.copy(
                        state = PendantRecordingDownloadState.TRANSCRIBING,
                        progress = 1f,
                        transferBytesPerSec = 0f
                    )
                }
                _overview.update {
                    it.copy(
                        activeSyncStage = "Transcribing ${recording.displayName} locally...",
                        etaSeconds = 0
                    )
                }

                var createdForThis = 0
                var allInsertedSafely = true
                for (segment in downloadedSegments) {
                    try {
                        val transcriptText = transcribeSegmentLocally(segment.wavFile)
                        database.transcriptDao().insert(
                            TranscriptEntity(
                                timestampMs = segment.startTimestampMs ?: System.currentTimeMillis(),
                                transcript = transcriptText,
                                durationSeconds = segment.durationSeconds.coerceAtLeast(1),
                                summaryStatus = SummaryStatus.QUEUED,
                                source = TranscriptSource.PENDANT,
                                audioFilePath = segment.wavFile.absolutePath
                            )
                        )
                        createdForThis += 1
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed saving synced segment ${segment.wavFile.name}", e)
                        allInsertedSafely = false
                    }
                }
                totalCreated += createdForThis

                // Safe custody reclaim ONLY after every WAV is flushed AND Room DB insert succeeded!
                if (shouldClear && allInsertedSafely && createdForThis > 0) {
                    reclaimPendantRecording(recording)
                }

                completedBytesBefore += targetRemainingBytes
                updateRecordingState(recording.id) {
                    it.copy(
                        state = PendantRecordingDownloadState.SYNCED,
                        progress = 1f,
                        createdTranscriptCount = createdForThis
                    )
                }
            }

            val finishedNow = System.currentTimeMillis()
            if (!cancelRequested && totalCreated > 0) {
                settingsRepository.setLastPendantSyncMs(finishedNow)
            }
            val summaryText = when {
                cancelRequested -> "Sync cancelled"
                totalCreated == 0 -> "No new audio segments synced"
                totalCreated == 1 -> "Synced 1 recording locally"
                else -> "Synced $totalCreated recordings locally"
            }
            _overview.update {
                it.copy(
                    isSyncing = false,
                    activeSyncRecordingId = null,
                    activeSyncStage = null,
                    overallProgress = if (cancelRequested) 0f else 1f,
                    transferBytesPerSec = 0f,
                    etaSeconds = 0,
                    lastSyncMs = if (!cancelRequested && totalCreated > 0) finishedNow else it.lastSyncMs,
                    lastSyncSummary = summaryText
                )
            }
            return Result.success(totalCreated)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Pendant storage sync failed", e)
            _overview.update {
                it.copy(
                    isSyncing = false,
                    activeSyncRecordingId = null,
                    activeSyncStage = null,
                    transferBytesPerSec = 0f,
                    etaSeconds = 0,
                    errorMessage = "Sync failed: ${e.message}"
                )
            }
            return Result.failure(e)
        } finally {
            syncMutex.unlock()
            // Refresh inventory after releasing mutex so synced/cleared items disappear cleanly
            if (!cancelRequested && isPendantConnectedWithStorage()) {
                scope.launch { refreshInventory() }
            }
        }
    }

    fun cancelSync() {
        cancelRequested = true
        activeDownloadJob?.cancel()
        scope.launch {
            runCatching { bleManager.writeStorageCommand(OmiStorageProtocol.encodeStopSyncCommand()) }
        }
        _overview.update {
            it.copy(
                activeSyncStage = "Cancelling..."
            )
        }
    }

    suspend fun deleteRecordingFromPendant(recordingId: String): Boolean = withContext(Dispatchers.IO) {
        val target = _overview.value.recordings.firstOrNull { it.id == recordingId } ?: return@withContext false
        val ok = syncMutex.withLock {
            reclaimPendantRecording(target)
        }
        if (ok) {
            refreshInventory()
        }
        ok
    }

    suspend fun clearAllPendantStorage(): Boolean = withContext(Dispatchers.IO) {
        val proto = _overview.value.protocol
        val ok = syncMutex.withLock {
            when (proto) {
                OmiStorageProtocolType.RING_BUFFER -> {
                    awaitStorageAck(OmiStorageProtocol.encodeRingClearCommand(), timeoutMs = 6_000L)
                }
                OmiStorageProtocolType.MULTI_FILE -> {
                    val files = _overview.value.recordings.sortedByDescending { it.fileIndex }
                    var allOk = true
                    for (f in files) {
                        if (!awaitLegacyByteStatus(
                                OmiStorageProtocol.encodeMultiFileDeleteCommand(f.fileIndex),
                                expected = 0,
                                timeoutMs = 5_000L
                            )
                        ) {
                            allOk = false
                        }
                    }
                    allOk
                }
                else -> {
                    awaitLegacyByteStatus(
                        OmiStorageProtocol.encodeLegacyStorageCommand(OmiStorageProtocol.CMD_LEGACY_CLEAR, 1, 0),
                        expected = OmiStorageProtocol.LEGACY_STATUS_CLEARED,
                        timeoutMs = 8_000L
                    )
                }
            }
        }
        if (ok) {
            _overview.update { it.copy(lastSyncSummary = "Cleared pendant storage") }
            refreshInventory()
        }
        ok
    }

    // ---- Protocol-Specific Download Loops ----

    private suspend fun downloadRingSlice(
        recording: PendantStoredRecording,
        completedBytesBefore: Long,
        totalBytesAll: Long
    ): List<SavedWavSegment> {
        val recordSize = lastRingInfo?.packetSize?.takeIf { it > 4 } ?: OmiStorageProtocol.RING_RECORD_SIZE
        val assembler = OmiStorageProtocol.RingStreamAssembler(recordSize = recordSize, startSeq = recording.startSeq)
        val decoder = OmiAudioDecoder().apply { setCodec(recording.codec) }

        val segments = mutableListOf<SavedWavSegment>()
        var currentWriter: StreamingWavWriter? = null
        var currentStartTsMs: Long? = recording.timestampMs
        var currentLastTsSec: Long? = recording.timestampMs?.div(1000L)

        val totalTargetBytes = recording.sizeBytes.coerceAtLeast(1L)
        var bytesReceived = 0L
        var done = false
        val speedMeter = TransferSpeedMeter()
        var lastUiUpdateMs = 0L

        fun closeCurrentSegment() {
            val w = currentWriter ?: return
            currentWriter = null
            w.finish()?.let { (file, durationSec) ->
                segments.add(SavedWavSegment(file, currentStartTsMs, durationSec))
            }
        }

        val collectorJob = scope.launch {
            bleManager.storageNotificationFlow.collect { packet ->
                if (done || cancelRequested || packet.isEmpty()) return@collect
                when (packet[0].toInt() and 0xFF) {
                    OmiStorageProtocol.NOTIFY_READ_BEGIN -> {
                        OmiStorageProtocol.parseRingReadBegin(packet)?.let { begin ->
                            assembler.reset(begin.transferStartSeq)
                        }
                    }
                    OmiStorageProtocol.NOTIFY_DATA -> {
                        val payload = packet.copyOfRange(1, packet.size)
                        bytesReceived += payload.size.toLong()
                        speedMeter.record(payload.size.toLong())

                        val records = assembler.feedDataPayload(payload)
                        for (rec in records) {
                            val recTsSec = rec.timestampSec.takeIf { OmiStorageProtocol.isPlausibleEpochSeconds(it) }
                            val gapSplit = recTsSec != null &&
                                currentLastTsSec != null &&
                                abs(recTsSec - currentLastTsSec!!) >= SEGMENT_GAP_THRESHOLD_SEC
                            val durationSplit = (currentWriter?.sampleCount ?: 0L) >= MAX_SEGMENT_SAMPLES

                            if (currentWriter != null && (gapSplit || durationSplit)) {
                                closeCurrentSegment()
                                currentStartTsMs = recTsSec?.times(1000L)
                            }
                            if (currentWriter == null) {
                                currentStartTsMs = recTsSec?.times(1000L) ?: recording.timestampMs
                                currentWriter = StreamingWavWriter(recordingsDir, "omi_sync_${System.currentTimeMillis()}_${segments.size}")
                            }
                            if (recTsSec != null) currentLastTsSec = recTsSec

                            for (frame in rec.opusFrames) {
                                val pcm = decoder.decodeRawFrame(frame)
                                if (pcm != null && pcm.isNotEmpty()) {
                                    currentWriter?.writeSamples(pcm)
                                }
                            }
                        }

                        val now = System.currentTimeMillis()
                        if (now - lastUiUpdateMs >= UI_THROTTLE_MS) {
                            lastUiUpdateMs = now
                            publishProgress(
                                recordingId = recording.id,
                                bytesDownloaded = bytesReceived,
                                targetBytes = totalTargetBytes,
                                completedBytesBefore = completedBytesBefore,
                                totalBytesAll = totalBytesAll,
                                bytesPerSec = speedMeter.bytesPerSecond()
                            )
                        }
                    }
                    OmiStorageProtocol.NOTIFY_DONE -> {
                        done = true
                    }
                }
            }
        }
        activeDownloadJob = collectorJob

        try {
            val packetCount = recording.packetCount.takeIf { it > 0 }
            val cmd = OmiStorageProtocol.encodeRingReadCommand(recording.startSeq, packetCount)
            if (!bleManager.writeStorageCommand(cmd)) {
                return emptyList()
            }

            var lastObservedBytes = 0L
            var idleSinceMs = System.currentTimeMillis()
            while (!done && !cancelRequested) {
                delay(200L)
                if (bytesReceived != lastObservedBytes) {
                    lastObservedBytes = bytesReceived
                    idleSinceMs = System.currentTimeMillis()
                } else if (System.currentTimeMillis() - idleSinceMs >= IDLE_DOWNLOAD_TIMEOUT_MS) {
                    Log.w(TAG, "Ring buffer download idle timeout after $bytesReceived bytes")
                    break
                }
            }
            if (cancelRequested) {
                bleManager.writeStorageCommand(OmiStorageProtocol.encodeStopSyncCommand())
            }
        } finally {
            done = true
            collectorJob.cancel()
            activeDownloadJob = null
            closeCurrentSegment()
        }
        return segments
    }

    private suspend fun downloadMultiFileOrLegacy(
        recording: PendantStoredRecording,
        isMultiFile: Boolean,
        completedBytesBefore: Long,
        totalBytesAll: Long
    ): List<SavedWavSegment> {
        val decoder = OmiAudioDecoder().apply { setCodec(recording.codec) }
        val segments = mutableListOf<SavedWavSegment>()
        var currentWriter: StreamingWavWriter? = null
        val totalTargetBytes = (recording.sizeBytes - recording.offsetBytes).coerceAtLeast(1L)
        var bytesReceived = 0L
        var done = false
        val speedMeter = TransferSpeedMeter()
        var lastUiUpdateMs = 0L

        fun closeCurrentSegment() {
            val w = currentWriter ?: return
            currentWriter = null
            w.finish()?.let { (file, durationSec) ->
                segments.add(SavedWavSegment(file, recording.timestampMs, durationSec))
            }
        }

        val collectorJob = scope.launch {
            bleManager.storageNotificationFlow.collect { packet ->
                if (done || cancelRequested || packet.isEmpty()) return@collect
                when (val parsed = OmiStorageProtocol.parseLegacyPacket(packet)) {
                    is LegacyPacket.Status -> {
                        if (parsed.code == OmiStorageProtocol.LEGACY_STATUS_EOF ||
                            parsed.code == OmiStorageProtocol.LEGACY_STATUS_CLEARED
                        ) {
                            done = true
                        }
                    }
                    is LegacyPacket.Ack -> Unit
                    is LegacyPacket.Frames -> {
                        bytesReceived += parsed.payloadBytes.toLong()
                        speedMeter.record(parsed.payloadBytes.toLong())

                        if (currentWriter != null && currentWriter!!.sampleCount >= MAX_SEGMENT_SAMPLES) {
                            closeCurrentSegment()
                        }
                        if (currentWriter == null) {
                            currentWriter = StreamingWavWriter(recordingsDir, "omi_sync_${System.currentTimeMillis()}_${segments.size}")
                        }
                        for (frame in parsed.frames) {
                            val pcm = decoder.decodeRawFrame(frame)
                            if (pcm != null && pcm.isNotEmpty()) {
                                currentWriter?.writeSamples(pcm)
                            }
                        }

                        val now = System.currentTimeMillis()
                        if (now - lastUiUpdateMs >= UI_THROTTLE_MS) {
                            lastUiUpdateMs = now
                            publishProgress(
                                recordingId = recording.id,
                                bytesDownloaded = bytesReceived,
                                targetBytes = totalTargetBytes,
                                completedBytesBefore = completedBytesBefore,
                                totalBytesAll = totalBytesAll,
                                bytesPerSec = speedMeter.bytesPerSecond()
                            )
                        }
                    }
                    null -> Unit
                }
            }
        }
        activeDownloadJob = collectorJob

        try {
            val cmd = if (isMultiFile) {
                OmiStorageProtocol.encodeMultiFileReadCommand(recording.fileIndex, recording.offsetBytes.toInt())
            } else {
                OmiStorageProtocol.encodeLegacyStorageCommand(
                    OmiStorageProtocol.CMD_LEGACY_READ,
                    recording.fileIndex,
                    recording.offsetBytes.toInt()
                )
            }
            if (!bleManager.writeStorageCommand(cmd)) {
                return emptyList()
            }

            var lastObservedBytes = 0L
            var idleSinceMs = System.currentTimeMillis()
            while (!done && !cancelRequested) {
                delay(200L)
                if (bytesReceived != lastObservedBytes) {
                    lastObservedBytes = bytesReceived
                    idleSinceMs = System.currentTimeMillis()
                } else if (System.currentTimeMillis() - idleSinceMs >= IDLE_DOWNLOAD_TIMEOUT_MS) {
                    Log.w(TAG, "Storage download idle timeout after $bytesReceived bytes")
                    break
                }
            }
            if (cancelRequested) {
                bleManager.writeStorageCommand(OmiStorageProtocol.encodeStopSyncCommand())
            }
        } finally {
            done = true
            collectorJob.cancel()
            activeDownloadJob = null
            closeCurrentSegment()
        }
        return segments
    }

    // ---- Local-Only Transcription ----

    private suspend fun transcribeSegmentLocally(wavFile: File): String {
        val settings = settingsRepository.getSettings()
        val preferredHd = settings.highAccuracySttModel
        val localHdModel = when {
            !preferredHd.isCloud &&
                preferredHd != com.harkenizer.app.data.HighAccuracySttModel.NONE &&
                highAccuracyStt.isInstalled(preferredHd) -> preferredHd
            else -> highAccuracyStt.firstInstalledModel()
        }

        if (localHdModel != null) {
            val hdResult = highAccuracyStt.transcribeWavFile(wavFile, localHdModel)
            val text = hdResult.getOrNull()?.trim()
            if (!text.isNullOrBlank()) {
                Log.i(TAG, "Locally transcribed synced pendant WAV with ${localHdModel.key}")
                return text
            }
        }

        if (transcriber.isInitialized.value) {
            val floats = withContext(Dispatchers.IO) {
                OfflineSttAudioUtils.readWav16kMonoToFloatArray(wavFile)
            }
            if (floats.isNotEmpty()) {
                val maxChunkSamples = OmiProtocol.TARGET_SAMPLE_RATE * 180 // <= 3 min chunks to cap RAM
                val parts = mutableListOf<String>()
                var offset = 0
                while (offset < floats.size) {
                    val end = (offset + maxChunkSamples).coerceAtMost(floats.size)
                    val shorts = ShortArray(end - offset) { i ->
                        (floats[offset + i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                    }
                    transcriber.transcribeImportedPcm(shorts).getOrNull()?.let { parts.add(it) }
                    offset = end
                }
                val joined = OfflineSttAudioUtils.joinChunkTranscripts(parts)
                if (joined.isNotBlank()) return joined
            }
        }

        return "[Audio synced from Omi pendant — download an on-device speech model in Settings to transcribe]"
    }

    // ---- Safe Custody Reclaim ----

    private suspend fun reclaimPendantRecording(recording: PendantStoredRecording): Boolean {
        return when (recording.protocol) {
            OmiStorageProtocolType.RING_BUFFER -> {
                val ringId = lastRingInfo?.let {
                    if ((it.advertisedCaps and OmiStorageProtocol.CAP_RING_ID) != 0) it.ringId else null
                }
                awaitStorageAck(
                    OmiStorageProtocol.encodeRingAdvanceCommand(recording.endSeq, ringId),
                    timeoutMs = 5_000L
                )
            }
            OmiStorageProtocolType.MULTI_FILE -> {
                awaitLegacyByteStatus(
                    OmiStorageProtocol.encodeMultiFileDeleteCommand(recording.fileIndex),
                    expected = 0,
                    timeoutMs = 5_000L
                )
            }
            else -> {
                awaitLegacyByteStatus(
                    OmiStorageProtocol.encodeLegacyStorageCommand(
                        OmiStorageProtocol.CMD_LEGACY_CLEAR,
                        recording.fileIndex,
                        0
                    ),
                    expected = OmiStorageProtocol.LEGACY_STATUS_CLEARED,
                    timeoutMs = 8_000L
                )
            }
        }
    }

    // ---- Low-Level BLE Request Helpers ----

    private suspend fun requestRingInfo(timeoutMs: Long): RingInfo? {
        var result: RingInfo? = null
        val job = scope.launch {
            bleManager.storageNotificationFlow.collect { packet ->
                val info = OmiStorageProtocol.parseRingInfo(packet)
                if (info != null) {
                    result = info
                }
            }
        }
        try {
            if (!bleManager.writeStorageCommand(OmiStorageProtocol.encodeRingInfoCommand())) {
                return null
            }
            withTimeoutOrNull(timeoutMs) {
                while (result == null) delay(40L)
            }
            return result
        } finally {
            job.cancel()
        }
    }

    private suspend fun peekRingPacketTimestampMs(seq: Long, recordSize: Int): Long? {
        val assembler = OmiStorageProtocol.RingStreamAssembler(recordSize = recordSize, startSeq = seq)
        var foundTsMs: Long? = null
        var done = false
        val job = scope.launch {
            bleManager.storageNotificationFlow.collect { packet ->
                if (packet.isEmpty() || foundTsMs != null) return@collect
                when (packet[0].toInt() and 0xFF) {
                    OmiStorageProtocol.NOTIFY_DATA -> {
                        val records = assembler.feedDataPayload(packet.copyOfRange(1, packet.size))
                        val ts = records.firstOrNull()?.timestampSec
                        if (ts != null && OmiStorageProtocol.isPlausibleEpochSeconds(ts)) {
                            foundTsMs = ts * 1000L
                        }
                    }
                    OmiStorageProtocol.NOTIFY_DONE -> done = true
                }
            }
        }
        try {
            if (!bleManager.writeStorageCommand(OmiStorageProtocol.encodeRingReadCommand(seq, packetCount = 1))) {
                return null
            }
            withTimeoutOrNull(2_000L) {
                while (foundTsMs == null && !done) delay(35L)
            }
            bleManager.writeStorageCommand(OmiStorageProtocol.encodeStopSyncCommand())
            return foundTsMs
        } finally {
            job.cancel()
        }
    }

    private suspend fun requestMultiFileList(timeoutMs: Long): List<MultiFileEntry> {
        var result: List<MultiFileEntry>? = null
        val job = scope.launch {
            bleManager.storageNotificationFlow.collect { packet ->
                val list = OmiStorageProtocol.parseMultiFileList(packet)
                if (list != null) result = list
            }
        }
        try {
            if (!bleManager.writeStorageCommand(OmiStorageProtocol.encodeListFilesCommand())) {
                return emptyList()
            }
            withTimeoutOrNull(timeoutMs) {
                while (result == null) delay(40L)
            }
            return result.orEmpty()
        } finally {
            job.cancel()
        }
    }

    private suspend fun awaitStorageAck(command: ByteArray, timeoutMs: Long): Boolean {
        var ack: RingAck? = null
        val job = scope.launch {
            bleManager.storageNotificationFlow.collect { packet ->
                val parsed = OmiStorageProtocol.parseRingAck(packet)
                if (parsed != null) ack = parsed
            }
        }
        try {
            if (!bleManager.writeStorageCommand(command)) return false
            withTimeoutOrNull(timeoutMs) {
                while (ack == null) delay(40L)
            }
            return ack?.isOk == true
        } finally {
            job.cancel()
        }
    }

    private suspend fun awaitLegacyByteStatus(command: ByteArray, expected: Int, timeoutMs: Long): Boolean {
        var matched: Boolean? = null
        val job = scope.launch {
            bleManager.storageNotificationFlow.collect { packet ->
                if (packet.size == 1) {
                    matched = (packet[0].toInt() and 0xFF) == expected
                }
            }
        }
        try {
            if (!bleManager.writeStorageCommand(command)) return false
            withTimeoutOrNull(timeoutMs) {
                while (matched == null) delay(40L)
            }
            return matched == true
        } finally {
            job.cancel()
        }
    }

    private fun publishProgress(
        recordingId: String,
        bytesDownloaded: Long,
        targetBytes: Long,
        completedBytesBefore: Long,
        totalBytesAll: Long,
        bytesPerSec: Float
    ) {
        val recProgress = (bytesDownloaded.toFloat() / targetBytes.toFloat()).coerceIn(0f, 1f)
        val overallProgress = ((completedBytesBefore + bytesDownloaded.coerceAtMost(targetBytes)).toFloat() / totalBytesAll.toFloat())
            .coerceIn(0f, 1f)
        val remainingAll = (totalBytesAll - (completedBytesBefore + bytesDownloaded)).coerceAtLeast(0L)
        val eta = OmiStorageProtocol.estimateRemainingTransferSeconds(remainingAll, bytesPerSec)

        _overview.update { prev ->
            prev.copy(
                overallProgress = overallProgress,
                transferBytesPerSec = bytesPerSec,
                etaSeconds = eta,
                recordings = prev.recordings.map { rec ->
                    if (rec.id == recordingId) {
                        rec.copy(
                            bytesDownloaded = bytesDownloaded,
                            progress = recProgress,
                            transferBytesPerSec = bytesPerSec
                        )
                    } else rec
                }
            )
        }
    }

    private fun updateRecordingState(
        recordingId: String,
        transform: (PendantStoredRecording) -> PendantStoredRecording
    ) {
        _overview.update { prev ->
            prev.copy(
                recordings = prev.recordings.map { if (it.id == recordingId) transform(it) else it }
            )
        }
    }

    private fun isPendantConnectedWithStorage(): Boolean {
        val state = bleManager.connectionState.value
        return !bleManager.isUsingPhoneMic.value &&
            bleManager.hasStorageService.value &&
            (state == BleConnectionState.CONNECTED || state == BleConnectionState.STREAMING)
    }

    private data class SavedWavSegment(
        val wavFile: File,
        val startTimestampMs: Long?,
        val durationSeconds: Int
    )

    private class TransferSpeedMeter {
        private val windowMs = 1_500L
        private val samples = ArrayDeque<Pair<Long, Long>>()
        private var windowBytes = 0L

        fun record(bytes: Long) {
            val now = System.currentTimeMillis()
            samples.addLast(now to bytes)
            windowBytes += bytes
            while (samples.isNotEmpty() && now - samples.first().first > windowMs) {
                windowBytes -= samples.removeFirst().second
            }
        }

        fun bytesPerSecond(): Float {
            if (samples.size < 2) return 0f
            val elapsedSec = ((samples.last().first - samples.first().first) / 1000f).coerceAtLeast(0.1f)
            return windowBytes / elapsedSec
        }
    }

    private class StreamingWavWriter(dir: File, baseName: String) {
        private val file = File(dir, "$baseName.wav")
        private val output = BufferedOutputStream(FileOutputStream(file), 16 * 1024)
        private var dataBytes = 0L
        var sampleCount = 0L
            private set

        init {
            output.write(ByteArray(WAV_HEADER_SIZE))
        }

        fun writeSamples(samples: ShortArray) {
            val bytes = OmiAudioDecoder.pcm16ToLittleEndianBytes(samples)
            output.write(bytes)
            dataBytes += bytes.size.toLong()
            sampleCount += samples.size.toLong()
        }

        fun finish(): Pair<File, Int>? {
            return try {
                output.flush()
                output.close()
                if (dataBytes <= 0L) {
                    file.delete()
                    null
                } else {
                    patchWavHeader(file, dataBytes)
                    val durationSec = (sampleCount / OmiProtocol.TARGET_SAMPLE_RATE.toDouble())
                        .roundToInt()
                        .coerceAtLeast(1)
                    file to durationSec
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed finalizing synced WAV file", e)
                runCatching { file.delete() }
                null
            }
        }

        private fun patchWavHeader(target: File, pcmDataBytes: Long) {
            val sampleRate = OmiProtocol.TARGET_SAMPLE_RATE
            val byteRate = sampleRate * 2
            val bb = ByteBuffer.allocate(WAV_HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
            bb.put('R'.code.toByte()); bb.put('I'.code.toByte()); bb.put('F'.code.toByte()); bb.put('F'.code.toByte())
            bb.putInt((36L + pcmDataBytes).toInt())
            bb.put('W'.code.toByte()); bb.put('A'.code.toByte()); bb.put('V'.code.toByte()); bb.put('E'.code.toByte())
            bb.put('f'.code.toByte()); bb.put('m'.code.toByte()); bb.put('t'.code.toByte()); bb.put(' '.code.toByte())
            bb.putInt(16)
            bb.putShort(1)
            bb.putShort(1)
            bb.putInt(sampleRate)
            bb.putInt(byteRate)
            bb.putShort(2)
            bb.putShort(16)
            bb.put('d'.code.toByte()); bb.put('a'.code.toByte()); bb.put('t'.code.toByte()); bb.put('a'.code.toByte())
            bb.putInt(pcmDataBytes.toInt())

            RandomAccessFile(target, "rw").use { raf ->
                raf.seek(0)
                raf.write(bb.array())
            }
        }
    }

    companion object {
        private const val TAG = "OmiStorageSyncManager"
        private const val WAV_HEADER_SIZE = 44
        private const val UI_THROTTLE_MS = 250L
        private const val IDLE_DOWNLOAD_TIMEOUT_MS = 8_000L
        private const val SEGMENT_GAP_THRESHOLD_SEC = 30L
        // ~20 minutes @ 16kHz mono
        private const val MAX_SEGMENT_SAMPLES = OmiProtocol.TARGET_SAMPLE_RATE * 60L * 20L
        // ~22 minutes of 444-byte ring packets (~0.11s/packet)
        private const val SINGLE_RING_SLICE_MAX_PACKETS = 12_000L
        private const val DEFAULT_RING_SLICE_PACKETS = 9_000L
        private const val MAX_RING_SLICES = 6
    }
}
