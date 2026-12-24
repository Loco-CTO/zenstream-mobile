package com.zenstream.zenstreammobile.ui.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlaybackException
import com.zenstream.zenstreammobile.model.MpvPlaybackSettings
import com.zenstream.zenstreammobile.model.PlayerEngine
import `is`.xyz.mpv.MPVLib
import java.io.File
import java.net.URI
import kotlin.math.max
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

internal val mpvCaptionOptions =
    mapOf(
        "sub-auto" to "no",
        "sid" to "no",
        "secondary-sid" to "no",
    )

internal fun mpvVideoRenderingOptions(settings: MpvPlaybackSettings = MpvPlaybackSettings()) =
    listOf(
        "profile" to settings.profile.storageValue,
        "scale" to settings.scaler.storageValue,
        "cscale" to settings.scaler.storageValue,
    )

internal fun mpvPlaybackPath(source: String): String =
    if (source.startsWith("file:", ignoreCase = true))
        runCatching { File(URI(source)).absolutePath }.getOrDefault(source)
    else source

data class EngineState(
    val positionSeconds: Double = 0.0,
    val durationSeconds: Double = 0.0,
    val bufferedSeconds: Double = 0.0,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val speed: Float = 1f,
    val ready: Boolean = false,
    val ended: Boolean = false,
    val error: String? = null,
    val errorTrackType: Int? = null,
    val media3: Media3PlaybackDetails? = null,
)

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal fun media3PlaybackErrorTrackType(
    errorType: Int?,
    rendererIndex: Int,
    rendererTypeAt: (Int) -> Int,
): Int? {
    if (errorType != ExoPlaybackException.TYPE_RENDERER || rendererIndex < 0) return null
    return runCatching { rendererTypeAt(rendererIndex) }
        .getOrNull()
        ?.takeIf { it == C.TRACK_TYPE_AUDIO || it == C.TRACK_TYPE_VIDEO }
}

internal fun playbackRecoveryMode(errorTrackType: Int?): String =
    if (errorTrackType == C.TRACK_TYPE_AUDIO) "audio-transcode" else "video-transcode"

internal fun media3PlaybackState(state: EngineState, playbackState: Int): EngineState {
    val activePlayback =
        playbackState == Player.STATE_BUFFERING || playbackState == Player.STATE_READY
    return state.copy(
        ready = playbackState == Player.STATE_READY,
        isBuffering = playbackState == Player.STATE_BUFFERING,
        ended = playbackState == Player.STATE_ENDED,
        error = if (activePlayback) null else state.error,
        errorTrackType = if (activePlayback) null else state.errorTrackType,
    )
}

internal class InitialSeekController {
    private var pendingPositionSeconds: Double? = null

    fun schedule(positionSeconds: Double) {
        pendingPositionSeconds = positionSeconds.takeIf { it.isFinite() && it > 0.0 }
    }

    fun consume(): Double? = pendingPositionSeconds.also { pendingPositionSeconds = null }

    fun cancel() {
        pendingPositionSeconds = null
    }
}

internal fun mpvPlaybackEnded(
    state: EngineState,
    sourceReady: Boolean,
    eofReached: Boolean?,
): Boolean = state.ended || (sourceReady && eofReached == true)

internal class MpvEndFileGate {
    private var sourceLoaded = false
    private var ignoreReplacementEnd = false

    fun onSourceLoading() {
        if (sourceLoaded) ignoreReplacementEnd = true
        sourceLoaded = true
    }

    fun onSourceReady() {
        ignoreReplacementEnd = false
    }

    fun shouldReportEndFile(eofReached: Boolean? = null): Boolean {
        if (eofReached != null) {
            ignoreReplacementEnd = false
            return eofReached
        }
        if (ignoreReplacementEnd) {
            ignoreReplacementEnd = false
            return false
        }
        return true
    }

    fun clear() {
        sourceLoaded = false
        ignoreReplacementEnd = false
    }
}

private data class PendingPlayback(
    val url: String,
    val startPositionSeconds: Double,
    val mimeType: String?,
    val playWhenReady: Boolean,
    val audioOrdinal: Int? = null,
)

interface PlaybackEngine {
    val state: StateFlow<EngineState>

    fun createView(context: Context): View

    fun currentPositionSeconds(): Double = state.value.positionSeconds

    /** Loads the source, optionally waiting for an authoritative caller to start it. */
    fun prepare(
        url: String,
        startPositionSeconds: Double,
        mimeType: String? = null,
        playWhenReady: Boolean = true,
    )

    fun play()

    fun pause()

    fun stop() = pause()

    fun stopAndThen(after: () -> Unit) {
        stop()
        after()
    }

    fun seekTo(positionSeconds: Double)

    fun setSpeed(value: Float)

    fun selectAudioTrack(ordinal: Int) = Unit

    fun setKnownHdr(value: Boolean) = Unit

    fun recoverLocal(trackType: Int?): Boolean = false

    fun release()
}

private fun redactPlaybackUrl(value: String): String =
    value.replace(Regex("(?i)([?&]access=)[^&\\s\\\"']+"), "$1<redacted>")

// Only accessed by the native owner. mpv_command("stop") requests termination.
// END_FILE (or completed native destruction) is the file ownership boundary.
internal class MpvSourceQueue(private val stopNative: () -> Unit) {
    private var next: (() -> Unit)? = null
    private val completions = mutableListOf<() -> Unit>()
    private var active = false
    private var stopping = false
    private var destroyed = false
    var started = false
        private set

    fun replace(load: () -> Unit) {
        if (destroyed) return
        next = load
        if (active) requestStop() else advance()
    }

    fun stop(after: () -> Unit) {
        next = null
        if (!active) return after()
        completions += after
        requestStop()
    }

    private fun requestStop() {
        if (stopping) return
        stopping = true
        started = false
        stopNative()
    }

    fun onStart() {
        started = active && !stopping
    }

    fun onEnd() {
        if (!active) return
        active = false
        started = false
        stopping = false
        val callbacks = completions.toList()
        completions.clear()
        callbacks.forEach { it() }
        advance()
    }

    private fun advance() {
        val load = next ?: return
        next = null
        active = true
        load()
    }

    fun destroyed() {
        destroyed = true
        next = null
        onEnd()
    }
}

// The JNI handle is process-wide. All engines share one FIFO, including final teardown.
private object MpvOwner {
    val handler by lazy {
        Handler(android.os.HandlerThread("ZenStream-mpv").apply { start() }.looper)
    }
}

class MpvPlaybackEngine(
    context: Context,
    private val settings: MpvPlaybackSettings = MpvPlaybackSettings(),
) : PlaybackEngine {
    private val context = context.applicationContext
    private val _state = MutableStateFlow(EngineState())
    override val state: StateFlow<EngineState> = _state
    private val handler = MpvOwner.handler
    private val main = Handler(Looper.getMainLooper())
    private val sources = MpvSourceQueue { MPVLib.command(arrayOf("stop")) }

    // UI-owned fields. Never wait for the native worker from a view callback.
    private var view: MpvTexture? = null
    private var lastRequest: PendingPlayback? = null
    private val localRecovery = LocalDecoderRecovery()
    private var knownHdr = false
    @Volatile private var released = false
    @Volatile private var detectedHdr = false
    @Volatile private var sourceGeneration = 0L

    // Mutable native state is confined to the handler, including observer processing.
    private var created = false
    private var initialized = false
    private var pending: PendingPlayback? = null
    private var software = false
    private var audioOrdinal: Int? = null
    private var sourceReady = false
    private var sourceLoadPending = false
    private var generation = 0L
    private var speed = 1.0
    private val initialSeek = InitialSeekController()
    private val endFileGate = MpvEndFileGate()

    override fun setKnownHdr(value: Boolean) {
        knownHdr = value
    }

    override fun recoverLocal(trackType: Int?): Boolean {
        val request = lastRequest?.takeIf { it.url.startsWith("file:") } ?: return false
        if (released || trackType == C.TRACK_TYPE_AUDIO || view == null) return false
        if (!localRecovery.attempt(trackType, knownHdr || detectedHdr)) return false
        prepare(request.url, currentPositionSeconds(), request.mimeType, request.playWhenReady)
        request.audioOrdinal?.let(::selectAudioTrack)
        return true
    }

    override fun selectAudioTrack(ordinal: Int) {
        require(ordinal >= 0)
        if (released) return
        lastRequest = lastRequest?.copy(audioOrdinal = ordinal)
        handler.post {
            audioOrdinal = ordinal
            if (!released && sources.started) applyAudioSelection()
        }
    }

    private fun applyAudioSelection() {
        if (!sourceReady || !initialized) return
        val ordinal = audioOrdinal ?: return
        val count = MPVLib.getPropertyInt("track-list/count") ?: return
        val index =
            (0 until count)
                .filter { MPVLib.getPropertyString("track-list/$it/type") == "audio" }
                .getOrNull(ordinal) ?: return
        MPVLib.getPropertyInt("track-list/$index/id")?.let { MPVLib.setPropertyInt("aid", it) }
    }

    private val eventObserver =
        object : MPVLib.EventObserver {
            override fun eventProperty(property: String) = Unit

            override fun eventProperty(property: String, value: Long) = Unit

            override fun eventProperty(property: String, value: Boolean) = Unit

            override fun eventProperty(property: String, value: String) = Unit

            override fun eventProperty(property: String, value: Double) = Unit

            override fun event(eventId: Int) {
                handler.post {
                    if (released) return@post
                    if (eventId == MPVLib.MpvEvent.MPV_EVENT_START_FILE) sources.onStart()
                    if (sources.started && generation == sourceGeneration) handleEvent(eventId)
                    if (eventId == MPVLib.MpvEvent.MPV_EVENT_END_FILE) sources.onEnd()
                }
            }

            private fun handleEvent(eventId: Int) {
                if (!released && sourceLoadPending && eventId in MPV_READY_EVENTS) {
                    detectedHdr =
                        MPVLib.getPropertyString("video-params/gamma") in
                            setOf("pq", "hlg", "smpte2084", "arib-std-b67")
                    sourceReady = true
                    sourceLoadPending = false
                    endFileGate.onSourceReady()
                    applyAudioSelection()
                    Log.d("ZenStreamPlayback", "MPV source became ready event=$eventId")
                    _state.value = _state.value.copy(ready = true, isBuffering = false)
                }
                if (!released && eventId == MPVLib.MpvEvent.MPV_EVENT_END_FILE) {
                    // MPV also emits END_FILE when loadfile replaces the current source. That
                    // stop event must not be mistaken for natural completion and advance Next Up.
                    // With keep-open enabled, eof-reached distinguishes a real playback end from
                    // those replacement events even if an earlier readiness event cleared the
                    // one-shot suppression flag.
                    val eofReached =
                        runCatching { MPVLib.getPropertyBoolean("eof-reached") }.getOrNull() == true
                    if (endFileGate.shouldReportEndFile(eofReached)) {
                        _state.value = _state.value.copy(ended = true)
                    }
                }
            }
        }
    private val ticker =
        object : Runnable {
            override fun run() {
                if (released) return
                if (!sources.started || generation != sourceGeneration || !sourceReady) {
                    handler.postDelayed(this, 250L)
                    return
                }
                val position =
                    runCatching { MPVLib.getPropertyDouble("time-pos") }.getOrNull() ?: 0.0
                val duration =
                    runCatching { MPVLib.getPropertyDouble("duration") }.getOrNull() ?: 0.0
                val paused = runCatching { MPVLib.getPropertyBoolean("pause") }.getOrNull() ?: true
                // keep-open=always can pause at EOF without emitting END_FILE. Poll the
                // EOF property too, but ignore the outgoing file while a source is loading.
                val eofReached =
                    runCatching { MPVLib.getPropertyBoolean("eof-reached") }.getOrNull()
                if (released || generation != sourceGeneration) {
                    if (!released) handler.postDelayed(this, 100L)
                    return
                }
                if (duration > 0.0) {
                    initialSeek.consume()?.let {
                        MPVLib.command(arrayOf("seek", it.toString(), "absolute+exact"))
                    }
                }
                _state.value =
                    _state.value.copy(
                        positionSeconds = position,
                        durationSeconds = duration,
                        bufferedSeconds =
                            position +
                                (runCatching {
                                        MPVLib.getPropertyDouble("demuxer-cache-duration")
                                    }
                                    .getOrNull() ?: 0.0),
                        isPlaying = !paused,
                        isBuffering =
                            runCatching {
                                    MPVLib.getPropertyBoolean("paused-for-cache") == true
                                }
                                .getOrDefault(false),
                        speed =
                            (runCatching { MPVLib.getPropertyDouble("speed") }.getOrNull() ?: 1.0)
                                .toFloat(),
                        ready = sourceReady,
                        ended = mpvPlaybackEnded(_state.value, sourceReady, eofReached),
                    )
                handler.postDelayed(this, 100L)
            }
        }

    override fun createView(context: Context): View {
        check(!released)
        return view ?: MpvTexture(context).also { view = it }
    }

    // The surface belongs to this session, not to either Activity window. TextureView
    // detaches its GL consumer on removal. Give the same texture to the new window.
    private inner class MpvTexture(context: Context) :
        android.view.TextureView(context), android.view.TextureView.SurfaceTextureListener {
        private var retained: android.graphics.SurfaceTexture? = null
        private var output: android.view.Surface? = null
        private var nativeFinished = false

        init {
            surfaceTextureListener = this
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (!released)
                retained?.let {
                    if (surfaceTexture !== it) setSurfaceTexture(it)
                }
        }

        override fun onSurfaceTextureAvailable(
            texture: android.graphics.SurfaceTexture,
            width: Int,
            height: Int,
        ) {
            if (released || retained != null) return
            retained = texture
            val surface = android.view.Surface(texture)
            output = surface
            // TextureView.handler is the UI handler. Creation must queue behind native teardown.
            this@MpvPlaybackEngine.handler.post {
                if (!released) {
                    try {
                        initialize(surface, width, height)
                    } catch (failure: Exception) {
                        reportInitializationFailure(failure)
                    } catch (failure: LinkageError) {
                        reportInitializationFailure(failure)
                    }
                }
            }
        }

        override fun onSurfaceTextureSizeChanged(
            texture: android.graphics.SurfaceTexture,
            width: Int,
            height: Int,
        ) {
            if (texture === retained && !released)
                this@MpvPlaybackEngine.handler.post {
                    if (initialized && !released) resize(width, height)
                }
        }

        override fun onSurfaceTextureUpdated(texture: android.graphics.SurfaceTexture) = Unit

        override fun onSurfaceTextureDestroyed(texture: android.graphics.SurfaceTexture): Boolean {
            if (texture !== retained) return true
            if (!nativeFinished) return false
            retained = null
            return true
        }

        fun finished() {
            nativeFinished = true
            output?.release()
            output = null
            if (surfaceTexture !== retained) {
                retained?.release()
                retained = null
            }
        }
    }

    private fun resize(width: Int, height: Int) {
        if (width > 0 && height > 0)
            MPVLib.setPropertyString("android-surface-size", "${width}x$height")
    }

    private fun reportInitializationFailure(failure: Throwable) {
        Log.e("ZenStreamPlayback", "mpv initialization failed: " + failure.javaClass.simpleName)
        if (!released) _state.value = EngineState(error = "mpv initialization failed")
    }

    private fun initialize(surface: android.view.Surface, width: Int, height: Int) {
        val configDir = context.filesDir.resolve("mpv-config").apply { mkdirs() }
        val cacheDir = context.cacheDir.resolve("mpv-cache").apply { mkdirs() }
        MPVLib.create(context)
        created = true
        MPVLib.setOptionString("config", "yes")
        MPVLib.setOptionString("config-dir", configDir.absolutePath)
        for (opt in arrayOf("gpu-shader-cache-dir", "icc-cache-dir")) MPVLib.setOptionString(
            opt,
            cacheDir.absolutePath,
        )
        mpvVideoRenderingOptions(settings).forEach { (name, value) ->
            MPVLib.setOptionString(name, value)
        }
        MPVLib.setOptionString("vo", settings.videoOutput.storageValue)
        MPVLib.setOptionString("ao", "aaudio")
        MPVLib.setOptionString("gpu-context", "android")
        MPVLib.setOptionString("opengl-es", "yes")
        MPVLib.setOptionString("hwdec", "mediacodec")
        MPVLib.setOptionString("hwdec-codecs", "h264,hevc,mpeg4,mpeg2video,vp8,vp9,av1")
        MPVLib.setOptionString("keep-open", "always")
        MPVLib.setOptionString("audio-client-name", "ZenStream")
        mpvCaptionOptions.forEach { (name, value) -> MPVLib.setOptionString(name, value) }

        MPVLib.init()
        MPVLib.setOptionString("vo", settings.videoOutput.storageValue)
        MPVLib.setOptionString("force-window", "no")
        MPVLib.setOptionString("idle", "yes")
        MPVLib.addObserver(eventObserver)
        MPVLib.attachSurface(surface)
        MPVLib.setOptionString("force-window", "yes")
        resize(width, height)
        initialized = true
        loadPending()
        handler.post(ticker)
    }

    private fun loadPending() {
        if (!initialized || pending == null) return
        sources.replace {
            val request = pending
            pending = null
            if (request != null) {
                MPVLib.setPropertyString("hwdec", if (software) "no" else "mediacodec")
                MPVLib.setPropertyString("aid", "auto")
                endFileGate.onSourceLoading()
                MPVLib.command(arrayOf("loadfile", mpvPlaybackPath(request.url), "replace"))
                MPVLib.setPropertyBoolean("pause", !request.playWhenReady)
                MPVLib.setPropertyDouble("speed", speed)
            }
        }
    }

    override fun prepare(
        url: String,
        startPositionSeconds: Double,
        mimeType: String?,
        playWhenReady: Boolean,
    ) {
        if (released) return
        val id = ++sourceGeneration
        localRecovery.source(url)
        val useSoftware = localRecovery.softwareVideo
        val request = PendingPlayback(url, startPositionSeconds, mimeType, playWhenReady)
        lastRequest = request
        _state.value = EngineState()
        handler.post {
            if (released || sourceGeneration != id) return@post
            generation = id
            detectedHdr = false
            software = useSoftware
            pending = request
            audioOrdinal = null
            sourceReady = false
            sourceLoadPending = true
            initialSeek.schedule(startPositionSeconds)
            loadPending()
        }
    }

    private fun setPlaying(value: Boolean) {
        if (released) return
        lastRequest = lastRequest?.copy(playWhenReady = value)
        handler.post {
            pending = pending?.copy(playWhenReady = value)
            if (!released && initialized && pending == null)
                MPVLib.setPropertyBoolean("pause", !value)
        }
    }

    override fun play() = setPlaying(true)

    override fun pause() = setPlaying(false)

    override fun stop() = stopAndThen {}

    override fun stopAndThen(after: () -> Unit) {
        if (released) {
            handler.post { main.post { after() } }
            return
        }
        sourceGeneration++
        lastRequest = null
        _state.value = EngineState()
        handler.post {
            pending = null
            sourceReady = false
            sourceLoadPending = false
            initialSeek.cancel()
            sources.stop { main.post { after() } }
        }
    }

    override fun seekTo(positionSeconds: Double) {
        if (released) return
        handler.post {
            if (released) return@post
            if (!sourceReady) initialSeek.schedule(positionSeconds)
            else {
                initialSeek.cancel()
                MPVLib.command(
                    arrayOf("seek", max(0.0, positionSeconds).toString(), "absolute+exact")
                )
            }
        }
    }

    override fun setSpeed(value: Float) {
        if (released) return
        handler.post {
            speed = value.coerceIn(.25f, 3f).toDouble()
            if (initialized && !released) MPVLib.setPropertyDouble("speed", speed)
        }
    }

    override fun release() {
        if (released) return
        released = true
        sourceGeneration++
        val retiring = view
        view = null
        handler.post {
            handler.removeCallbacks(ticker)
            if (initialized) {
                MPVLib.removeObserver(eventObserver)
                MPVLib.setPropertyString("force-window", "no")
                MPVLib.setPropertyString("vo", "null")
                MPVLib.detachSurface()
                initialized = false
            }
            if (created) {
                MPVLib.destroy()
                created = false
            }
            sources.destroyed()
            main.post { retiring?.finished() }
        }
    }
}

private val MPV_READY_EVENTS =
    setOf(
        MPVLib.MpvEvent.MPV_EVENT_FILE_LOADED,
        MPVLib.MpvEvent.MPV_EVENT_PLAYBACK_RESTART,
    )

fun createPlaybackEngine(
    engine: PlayerEngine,
    context: Context,
    mpvPlaybackSettings: MpvPlaybackSettings = MpvPlaybackSettings(),
    requireStreamingAllowed: () -> Unit = {},
): PlaybackEngine =
    when (engine) {
        PlayerEngine.MEDIA3 ->
            Media3PlaybackEngine(requireStreamingAllowed = requireStreamingAllowed)
        PlayerEngine.MPV -> MpvPlaybackEngine(context, mpvPlaybackSettings)
    }
