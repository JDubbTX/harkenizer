package com.harkenizer.app.ble

enum class PendantCaptureMode(
    val key: String,
    val label: String,
    val shortLabel: String,
    val description: String
) {
    LIVE_STREAM(
        key = "live_stream",
        label = "Live Streaming",
        shortLabel = "Live",
        description = "Streams audio live from your pendant for real-time captions. Automatically recovers out-of-range recordings when reconnecting."
    ),
    STORE_AND_SYNC(
        key = "store_and_sync",
        label = "Store & Sync (Battery Saver)",
        shortLabel = "Store & Sync",
        description = "Keeps Bluetooth connected for button & battery while saving audio on the pendant. Zero 24/7 live transcription drain on your phone."
    );

    companion object {
        fun fromKey(key: String?): PendantCaptureMode =
            entries.firstOrNull { it.key == key } ?: LIVE_STREAM
    }
}

enum class PendantSyncSchedule(
    val key: String,
    val label: String,
    val shortLabel: String,
    val intervalMs: Long
) {
    MANUAL_ONLY("manual", "Manual only", "Manual", 0L),
    ON_CHARGING("charging", "While charging", "Charging", 0L),
    EVERY_1_HOUR("1h", "Every 1 hour", "1h", 1L * 60L * 60L * 1000L),
    EVERY_3_HOURS("3h", "Every 3 hours", "3h", 3L * 60L * 60L * 1000L),
    EVERY_6_HOURS("6h", "Every 6 hours", "6h", 6L * 60L * 60L * 1000L),
    EVERY_12_HOURS("12h", "Every 12 hours", "12h", 12L * 60L * 60L * 1000L);

    companion object {
        fun fromKey(key: String?): PendantSyncSchedule =
            entries.firstOrNull { it.key == key } ?: ON_CHARGING
    }
}

enum class PendantRecordingDownloadState {
    IDLE,
    QUEUED,
    DOWNLOADING,
    TRANSCRIBING,
    SYNCED,
    ERROR
}

data class PendantStoredRecording(
    val id: String,
    val displayName: String,
    val protocol: OmiStorageProtocolType,
    val fileIndex: Int = 0,
    val startSeq: Long = 0L,
    val endSeq: Long = 0L,
    val sizeBytes: Long = 0L,
    val offsetBytes: Long = 0L,
    val packetCount: Int = 0,
    val timestampMs: Long? = null,
    val endTimestampMs: Long? = null,
    val estimatedDurationSeconds: Int = 0,
    val codec: OmiAudioCodec = OmiAudioCodec.OPUS,
    val rtcValid: Boolean = false,
    val droppedPackets: Long = 0L,
    val state: PendantRecordingDownloadState = PendantRecordingDownloadState.IDLE,
    val bytesDownloaded: Long = 0L,
    val progress: Float = 0f,
    val transferBytesPerSec: Float = 0f,
    val errorMessage: String? = null,
    val createdTranscriptCount: Int = 0
)

data class PendantStorageOverview(
    val supported: Boolean = false,
    val protocol: OmiStorageProtocolType = OmiStorageProtocolType.UNKNOWN,
    val firmwareRevision: String? = null,
    val hardwareRevision: String? = null,
    val totalUsedBytes: Long = 0L,
    val freeBytes: Long? = null,
    val capacityBytes: Long? = null,
    val unreadPacketCount: Long = 0L,
    val droppedPackets: Long = 0L,
    val rtcValid: Boolean = false,
    val lastRefreshedMs: Long = 0L,
    val isScanningStorage: Boolean = false,
    val isSyncing: Boolean = false,
    val activeSyncRecordingId: String? = null,
    val activeSyncStage: String? = null,
    val overallProgress: Float = 0f,
    val transferBytesPerSec: Float = 0f,
    val etaSeconds: Int = 0,
    val lastSyncMs: Long = 0L,
    val lastSyncSummary: String? = null,
    val errorMessage: String? = null,
    val recordings: List<PendantStoredRecording> = emptyList()
)
