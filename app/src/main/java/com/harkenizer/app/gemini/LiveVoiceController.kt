package com.harkenizer.app.gemini

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

enum class LiveVoiceBackend {
    NONE,
    ON_DEVICE_NANO,
    CLOUD_API
}

/**
 * Unified coordinator for 2-way Live Voice sessions, routing cleanly between the $0 free
 * on-device Gemini Nano engine ([NanoLiveVoiceSession]) and the cloud Gemini Live WebSocket API
 * ([GeminiLiveSession]) while exposing a single reactive state surface to the UI, notification,
 * and Android Auto.
 */
class LiveVoiceController(
    private val cloudSession: GeminiLiveSession,
    private val nanoSession: NanoLiveVoiceSession
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _activeBackend = MutableStateFlow(LiveVoiceBackend.NONE)
    val activeBackend: StateFlow<LiveVoiceBackend> = _activeBackend.asStateFlow()

    private val _state = MutableStateFlow(LiveSessionState.IDLE)
    val state: StateFlow<LiveSessionState> = _state.asStateFlow()

    private val _turns = MutableStateFlow<List<LiveChatTurn>>(emptyList())
    val turns: StateFlow<List<LiveChatTurn>> = _turns.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private val _activeAudioRoute = MutableStateFlow<String?>(null)
    val activeAudioRoute: StateFlow<String?> = _activeAudioRoute.asStateFlow()

    private val _statusDetail = MutableStateFlow<String?>(null)
    val statusDetail: StateFlow<String?> = _statusDetail.asStateFlow()

    init {
        scope.launch {
            cloudSession.state.collect { st ->
                if (_activeBackend.value == LiveVoiceBackend.CLOUD_API) {
                    _state.value = st
                    if (st == LiveSessionState.IDLE) {
                        _activeBackend.value = LiveVoiceBackend.NONE
                        _statusDetail.value = null
                    }
                }
            }
        }
        scope.launch {
            cloudSession.turns.collect { list ->
                if (_activeBackend.value == LiveVoiceBackend.CLOUD_API) {
                    _turns.value = list
                }
            }
        }
        scope.launch {
            cloudSession.errorMessage.collect { err ->
                if (_activeBackend.value == LiveVoiceBackend.CLOUD_API) {
                    _errorMessage.value = err
                }
            }
        }
        scope.launch {
            cloudSession.activeAudioRoute.collect { route ->
                if (_activeBackend.value == LiveVoiceBackend.CLOUD_API) {
                    _activeAudioRoute.value = route
                }
            }
        }

        scope.launch {
            nanoSession.state.collect { st ->
                if (_activeBackend.value == LiveVoiceBackend.ON_DEVICE_NANO) {
                    _state.value = st
                    if (st == LiveSessionState.IDLE) {
                        _activeBackend.value = LiveVoiceBackend.NONE
                        _statusDetail.value = null
                    }
                }
            }
        }
        scope.launch {
            nanoSession.turns.collect { list ->
                if (_activeBackend.value == LiveVoiceBackend.ON_DEVICE_NANO) {
                    _turns.value = list
                }
            }
        }
        scope.launch {
            nanoSession.errorMessage.collect { err ->
                if (_activeBackend.value == LiveVoiceBackend.ON_DEVICE_NANO) {
                    _errorMessage.value = err
                }
            }
        }
        scope.launch {
            nanoSession.activeAudioRoute.collect { route ->
                if (_activeBackend.value == LiveVoiceBackend.ON_DEVICE_NANO) {
                    _activeAudioRoute.value = route
                }
            }
        }
        scope.launch {
            nanoSession.statusDetail.collect { detail ->
                if (_activeBackend.value == LiveVoiceBackend.ON_DEVICE_NANO) {
                    _statusDetail.value = detail
                }
            }
        }
    }

    fun isActive(): Boolean {
        return cloudSession.isActive() || nanoSession.isActive()
    }

    fun startCloud(
        apiKey: String,
        model: String,
        voiceName: String,
        systemInstruction: String,
        usePendantMic: Boolean,
        preferCarAudio: Boolean = false,
        tools: JSONArray? = null,
        onExecuteTool: (suspend (name: String, args: JSONObject) -> JSONObject)? = null,
        onIdleTimeout: (() -> Unit)? = null
    ) {
        if (nanoSession.isActive()) {
            nanoSession.stop(playEndTone = false)
        }
        _activeBackend.value = LiveVoiceBackend.CLOUD_API
        _statusDetail.value = null
        _errorMessage.value = null
        _turns.value = emptyList()
        cloudSession.start(
            apiKey = apiKey,
            model = model,
            voiceName = voiceName,
            systemInstruction = systemInstruction,
            usePendantMic = usePendantMic,
            preferCarAudio = preferCarAudio,
            tools = tools,
            onExecuteTool = onExecuteTool,
            onIdleTimeout = onIdleTimeout
        )
    }

    fun startOnDevice(
        systemInstruction: String,
        usePendantMic: Boolean,
        preferCarAudio: Boolean = false,
        onIdleTimeout: (() -> Unit)? = null
    ) {
        if (cloudSession.isActive()) {
            cloudSession.stop(playEndTone = false)
        }
        _activeBackend.value = LiveVoiceBackend.ON_DEVICE_NANO
        _errorMessage.value = null
        _turns.value = emptyList()
        nanoSession.start(
            systemInstruction = systemInstruction,
            usePendantMic = usePendantMic,
            preferCarAudio = preferCarAudio,
            onIdleTimeout = onIdleTimeout
        )
    }

    fun feedPendantPcm(samples: ShortArray) {
        when (_activeBackend.value) {
            LiveVoiceBackend.ON_DEVICE_NANO -> nanoSession.feedPendantPcm(samples)
            LiveVoiceBackend.CLOUD_API -> cloudSession.feedPendantPcm(samples)
            LiveVoiceBackend.NONE -> Unit
        }
    }

    fun stop(playEndTone: Boolean = true): LiveSessionStopResult {
        val result = when (_activeBackend.value) {
            LiveVoiceBackend.ON_DEVICE_NANO -> nanoSession.stop(playEndTone)
            LiveVoiceBackend.CLOUD_API -> cloudSession.stop(playEndTone)
            LiveVoiceBackend.NONE -> {
                if (nanoSession.isActive()) {
                    nanoSession.stop(playEndTone)
                } else if (cloudSession.isActive()) {
                    cloudSession.stop(playEndTone)
                } else {
                    LiveSessionStopResult("", 0.0, 0.0)
                }
            }
        }
        _activeBackend.value = LiveVoiceBackend.NONE
        _state.value = LiveSessionState.IDLE
        _statusDetail.value = null
        return result
    }
}
