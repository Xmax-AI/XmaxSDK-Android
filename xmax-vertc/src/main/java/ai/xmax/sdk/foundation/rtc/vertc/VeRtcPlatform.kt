//
//  VeRtcPlatform.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.rtc.vertc

import ai.xmax.sdk.AudioFrame
import ai.xmax.sdk.VideoFrame
import ai.xmax.sdk.XmaxError
import ai.xmax.sdk.XmaxErrorCode
import ai.xmax.sdk.XmaxLogger
import ai.xmax.sdk.foundation.rtc.media.RtcAudioConverter
import ai.xmax.sdk.foundation.rtc.RtcEventListener
import ai.xmax.sdk.foundation.rtc.RtcPlatform
import ai.xmax.sdk.foundation.rtc.RtcQualityListener
import ai.xmax.sdk.foundation.rtc.room.RtcRoom
import ai.xmax.sdk.foundation.rtc.VideoEncodingConfiguration
import android.content.Context
import android.os.SystemClock
import com.ss.bytertc.engine.RTCEngine
import com.ss.bytertc.engine.data.AudioChannel
import com.ss.bytertc.engine.data.AudioFormat
import com.ss.bytertc.engine.data.AudioRoute
import com.ss.bytertc.engine.data.AudioSampleRate
import com.ss.bytertc.engine.data.AudioSourceType
import com.ss.bytertc.engine.data.EngineConfig
import com.ss.bytertc.engine.data.ReturnStatus
import com.ss.bytertc.engine.data.StreamInfo
import com.ss.bytertc.engine.data.VideoSourceType
import com.ss.bytertc.engine.handler.IRTCEngineEventHandler
import com.ss.bytertc.engine.type.ConnectionState
import com.ss.bytertc.engine.type.PerformanceAlarmMode
import com.ss.bytertc.engine.type.PerformanceAlarmReason
import com.ss.bytertc.engine.type.SourceWantedData
import com.ss.bytertc.engine.utils.AudioFrame as VeRtcAudioFrame

/**
 * Loads Volcengine only for sessions that use its RTC credentials.
 *
 * @param context The application context for native RTC resources.
 * @param appId The App ID from the realtime session.
 * @return The engine and its provider-specific operations.
 */
internal fun createVeRtcEngine(
    context: Context,
    appId: String,
): RtcPlatform = try {
    VeRtcPlatform(context, appId)
} catch (error: NoClassDefFoundError) {
    throw XmaxError(
        XmaxErrorCode.RTC_ERROR,
        "Volcengine RTC requires the com.volcengine:VolcEngineRTC dependency",
        cause = error,
    )
}

/**
 * Adapts Volcengine's external input and realtime result streams.
 *
 * @param context The application context for native RTC resources.
 * @param appId The App ID from the realtime session.
 */
internal class VeRtcPlatform(
    context: Context,
    appId: String,
) : RtcPlatform {

    /**
     * The status and timing of external video submissions for this engine.
     */
    private val videoPushResults = VeRtcVideoPushResults()

    /**
     * The room owned by the current engine lease.
     */
    @Volatile
    private var activeRoom: VeRtcRoom? = null

    /**
     * The receiver of publication and signaling events.
     */
    @Volatile
    private var events: RtcEventListener? = null

    /**
     * The active quality and statistics receiver.
     */
    @Volatile
    private var quality: RtcQualityListener? = null

    /**
     * Retains the native callback handler until engine destruction completes.
     */
    private val engineHandler = object : IRTCEngineEventHandler() {
        /**
         * Reports terminal connectivity errors through the active room.
         */
        override fun onConnectionStateChanged(
            state: Int,
            reason: Int,
        ) {
            if (state == ConnectionState.CONNECTION_STATE_FAILED.value) {
                activeRoom?.fail("VERTC_CONNECTION_FAILED ($reason)")
            }
        }

        /**
         * Forwards performance changes relevant to the uplink quality policy.
         */
        override fun onPerformanceAlarms(
            streamId: String,
            info: StreamInfo?,
            mode: PerformanceAlarmMode,
            reason: PerformanceAlarmReason,
            suggestion: SourceWantedData?,
        ) {
            if (activeRoom == null) return
            val limited = when (reason) {
                PerformanceAlarmReason.PERFORMANCE_FALLBACKED -> true
                PerformanceAlarmReason.PERFORMANCE_RESUMED -> false
                else -> return
            }
            quality?.onPerformanceAlarm(
                limited,
                suggestion?.width ?: 0,
                suggestion?.height ?: 0,
                suggestion?.frameRate ?: 0,
            )
        }
    }

    /**
     * The native engine initialized with the session's App ID.
     */
    private val engine = RTCEngine.createRTCEngine(
        EngineConfig().apply {
            this.context = context.applicationContext
            appID = appId
        },
        engineHandler,
    ) ?: throw veRtcError("createRTCEngine")

    init {
        try {
            requireVeRtcSuccess(engine.setDefaultAudioRoute(AudioRoute.AUDIO_ROUTE_SPEAKERPHONE), "setDefaultAudioRoute")
        } catch (error: Throwable) {
            runCatching(RTCEngine::destroyRTCEngine).onFailure {
                if (it !== error) error.addSuppressed(it)
            }
            throw error
        }
    }

    /**
     * Releases the native singleton once the room has left.
     */
    override fun destroyEngine() {
        try {
            activeRoom?.destroy()
        } finally {
            RTCEngine.destroyRTCEngine()
        }
    }

    /**
     * Sets the configured dimensions, frame rate, bitrate bounds, and degradation preference.
     */
    override fun configureVideoEncoding(
        configuration: VideoEncodingConfiguration,
    ): Int = engine.setVideoEncoderConfig(
        VeRtcVideoConverter.makeEncoderConfiguration(configuration),
    )

    /**
     * Pushes a video frame from the SDK's local media pipeline.
     *
     * @param frame The frame supplied by the SDK media pipeline.
     * @param seiData The optional SEI payload when there is no local generation task.
     */
    override fun pushExternalVideoFrame(
        frame: VideoFrame,
        seiData: ByteArray?,
    ) {
        val generation = activeRoom?.generationFrames
        if (generation == null) {
            submitVideoFrame(frame, seiData)
        } else {
            generation.pushLocalFrame(frame, seiData) { payload ->
                submitVideoFrame(frame, payload)
            }
        }
    }

    /**
     * Submits one video frame and records the VeRTC push result.
     *
     * @param frame The SDK video frame.
     * @param seiData The payload to attach to the native frame.
     * @return True if VeRTC accepted the submission.
     */
    private fun submitVideoFrame(
        frame: VideoFrame,
        seiData: ByteArray?,
    ): Boolean {
        val nativeFrame = VeRtcVideoConverter.convertFrame(
            frame,
            seiData,
        )
        val submittedAtUs = SystemClock.elapsedRealtimeNanos() / 1_000L
        val result = engine.pushExternalVideoFrame(nativeFrame)
        videoPushResults.record(result, nativeFrame.timestampUs, submittedAtUs)?.let { warning ->
            XmaxLogger.rtc.warn(message = { warning })
        }
        return result >= 0
    }

    /**
     * Pushes one packet of mono PCM16 at 48 kHz.
     *
     * @param frame A 10 ms mono PCM16 packet at 48 kHz.
     */
    override fun pushExternalAudioFrame(
        frame: AudioFrame,
    ) {
        val result = engine.pushExternalAudioFrame(
            VeRtcAudioFrame(
                RtcAudioConverter.convertFrame(frame),
                AudioFrame.samplesPerFrame,
                AudioSampleRate.AUDIO_SAMPLE_RATE_48000,
                AudioChannel.AUDIO_CHANNEL_MONO,
            ),
        )
        if (result != ReturnStatus.RETURN_STATUS_WRONG_STATE.value()) {
            requireVeRtcSuccess(result, "pushExternalAudioFrame")
        }
    }

    /**
     * Selects external video without starting the vendor camera.
     */
    override fun useExternalVideoSource(): Int =
        engine.setVideoSourceType(VideoSourceType.VIDEO_SOURCE_TYPE_EXTERNAL)

    /**
     * Selects external PCM without starting the vendor microphone.
     */
    override fun startExternalAudioSource(): Int =
        engine.setAudioSourceType(AudioSourceType.AUDIO_SOURCE_TYPE_EXTERNAL)

    /**
     * Restores the default source type without starting audio capture.
     */
    override fun stopExternalAudioSource(): Int =
        engine.setAudioSourceType(AudioSourceType.AUDIO_SOURCE_TYPE_INTERNAL)

    /**
     * Replaces the RTC media and signaling receiver.
     */
    override fun setEventListener(listener: RtcEventListener?) {
        events = listener
    }

    /**
     * Replaces the RTC quality and statistics receiver.
     */
    override fun setQualityListener(listener: RtcQualityListener?) {
        quality = listener
    }

    /**
     * Creates the native room under this engine's exclusive lease.
     */
    override fun createRoom(
        roomId: String,
    ): RtcRoom? {
        if (activeRoom != null) return null
        val room = engine.createRTCRoom(roomId) ?: return null
        return VeRtcRoom(
            roomId = roomId,
            nativeRoom = room,
            engine = engine,
            events = { events },
            quality = { quality },
            onDestroy = {
                activeRoom = null
            },
        ).also { activeRoom = it }
    }
}

/**
 * Maps native method failures to the common RTC error category.
 *
 * @param operation The native operation name.
 * @param result The native error code, if supplied.
 * @return An RTC error suitable for the shared session lifecycle.
 */
internal fun veRtcError(
    operation: String,
    result: Number? = null,
): XmaxError = XmaxError(
    XmaxErrorCode.RTC_ERROR,
    "Volcengine RTC $operation failed" + (result?.let { " ($it)" } ?: ""),
)

/**
 * Throws when a native operation rejects the request.
 *
 * @param result The native return code.
 * @param operation The native operation name.
 */
internal fun requireVeRtcSuccess(
    result: Int,
    operation: String,
) {
    if (result < 0) throw veRtcError(operation, result)
}
