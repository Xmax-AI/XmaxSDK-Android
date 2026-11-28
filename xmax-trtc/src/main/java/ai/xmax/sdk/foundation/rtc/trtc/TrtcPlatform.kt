//
//  TrtcPlatform.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.rtc.trtc

import ai.xmax.sdk.AudioFrame
import ai.xmax.sdk.VideoContentMode
import ai.xmax.sdk.VideoFrame
import ai.xmax.sdk.XmaxError
import ai.xmax.sdk.XmaxErrorCode
import ai.xmax.sdk.XmaxLogger
import ai.xmax.sdk.foundation.rtc.RtcEventListener
import ai.xmax.sdk.foundation.rtc.RtcPlatform
import ai.xmax.sdk.foundation.rtc.RtcQualityListener
import ai.xmax.sdk.foundation.rtc.RtcRemoteAudioFrameListener
import ai.xmax.sdk.foundation.rtc.RtcRemoteVideoSink
import ai.xmax.sdk.foundation.rtc.RtcRoom
import ai.xmax.sdk.foundation.rtc.VideoEncodingConfiguration
import android.content.Context
import android.view.TextureView
import android.view.View
import com.tencent.trtc.TRTCCloud
import com.tencent.trtc.TRTCCloudDef

/**
 * Loads Tencent RTC only for a TRTC session.
 *
 * @param context The application context.
 * @return The acquired native platform.
 */
internal fun createTrtcEngine(context: Context): RtcPlatform = try {
    TrtcPlatform(TRTCCloud.sharedInstance(context.applicationContext))
} catch (error: NoClassDefFoundError) {
    throw trtcError("TRTC requires the com.tencent.liteav:LiteAVSDK_TRTC dependency", error)
} catch (error: UnsatisfiedLinkError) {
    throw trtcError("TRTC native libraries could not be loaded", error)
}

/**
 * Adapts Xmax-owned video and audio capture and Tencent's remote media callbacks.
 *
 * @property cloud The singleton Tencent SDK owned by this RTC lease.
 */
internal class TrtcPlatform(
    private val cloud: TRTCCloud,
) : RtcPlatform {

    /**
     * The custom remote texture renderer.
     */
    private val videoRenderer = TrtcRemoteVideoSink()

    /**
     * The native PTS offset from the SDK monotonic capture clock.
     */
    private val ptsOffset by lazy {
        TRTCCloud.generateCustomPTS() - System.nanoTime() / 1_000_000L
    }

    /**
     * The room currently attached to the engine.
     */
    @Volatile
    private var activeRoom: TrtcRoom? = null

    /**
     * The event listener owning the active RTC lease.
     */
    @Volatile
    private var events: RtcEventListener? = null

    /**
     * The listener receiving engine quality metrics.
     */
    @Volatile
    private var quality: RtcQualityListener? = null

    /**
     * The current remote video callback, scoped to the active room.
     */
    @Volatile
    private var videoListener: Pair<String, RtcRemoteVideoSink>? = null

    /**
     * The user whose audio is being observed.
     */
    private var audioListenerUser: String? = null

    /**
     * Releases room callbacks, the custom renderer, and the native engine.
     */
    override fun destroyEngine() {
        try {
            activeRoom?.destroy()
        } finally {
            videoRenderer.close()
            TRTCCloud.destroySharedInstance()
        }
    }

    /**
     * Applies TRTC encoder settings without altering the SDK's captured frame dimensions.
     */
    override fun configureVideoEncoding(configuration: VideoEncodingConfiguration): Int {
        cloud.setVideoEncoderParam(TrtcVideoConverter.encoder(configuration))
        cloud.setNetworkQosParam(TrtcVideoConverter.qos(configuration.encoderPreference))
        return 0
    }

    /**
     * Submits a captured frame and any associated signaling metadata.
     */
    override fun pushExternalVideoFrame(frame: VideoFrame, seiData: ByteArray?) {
        if (seiData != null && !cloud.sendSEIMsg(seiData, 1)) {
            XmaxLogger.rtc.warn(message = { "TRTC rejected video SEI metadata" })
        }
        cloud.sendCustomVideoData(
            TrtcRoom.STREAM,
            TrtcVideoConverter.frame(frame, timestampMs(frame.timestampUs)),
        )
    }

    /**
     * Submits one locally captured 10 ms PCM packet.
     */
    override fun pushExternalAudioFrame(frame: AudioFrame) {
        cloud.sendCustomAudioData(
            TRTCCloudDef.TRTCAudioFrame().apply {
                data = frame.dataBytes()
                sampleRate = AudioFrame.sampleRate
                channel = AudioFrame.channelCount
                timestamp = timestampMs(frame.timestampUs)
            },
        )
    }

    /**
     * Selects external video without starting Tencent's camera capture.
     */
    override fun useExternalVideoSource(): Int {
        cloud.enableCustomVideoCapture(TrtcRoom.STREAM, true)
        return 0
    }

    /**
     * Starts audio publication with only the PCM captured by Xmax.
     */
    override fun startExternalAudioSource(): Int {
        cloud.enableCustomAudioCapture(true)
        cloud.startLocalAudio(TRTCCloudDef.TRTC_AUDIO_QUALITY_DEFAULT)
        return 0
    }

    /**
     * Stops custom PCM publication before clearing the native capture mode.
     */
    override fun stopExternalAudioSource(): Int {
        cloud.stopLocalAudio()
        cloud.enableCustomAudioCapture(false)
        return 0
    }

    /**
     * Attaches the SDK's texture to the decoded stream.
     */
    override fun bindRemoteVideo(userId: String, view: View, contentMode: VideoContentMode): Int {
        val texture = view as? TextureView ?: return -1
        videoRenderer.bind(userId, texture, contentMode)
        return 0
    }

    /**
     * Clears display output for a remote publisher without changing its subscription.
     */
    override fun unbindRemoteVideo(userId: String): Int {
        videoRenderer.unbind(userId)
        return 0
    }

    /**
     * Observes and renders decoded I420 pixels before the native callback returns.
     */
    override fun setRemoteVideoFrameListener(streamId: String, listener: RtcRemoteVideoSink?): Int {
        if (listener == null) {
            if (videoListener?.first != streamId) return 0
            videoListener = null
            // TRTC validates both formats before clearing the callback.
            return cloud.setRemoteVideoRenderListener(
                streamId,
                TRTCCloudDef.TRTC_VIDEO_PIXEL_FORMAT_I420,
                TRTCCloudDef.TRTC_VIDEO_BUFFER_TYPE_BYTE_ARRAY,
                null,
            )
        }

        val room = activeRoom ?: return -1
        val registration = streamId to listener
        videoListener = registration
        return cloud.setRemoteVideoRenderListener(
            streamId,
            TRTCCloudDef.TRTC_VIDEO_PIXEL_FORMAT_I420,
            TRTCCloudDef.TRTC_VIDEO_BUFFER_TYPE_BYTE_ARRAY,
        ) { userId, streamType, frame ->
            if (activeRoom === room && videoListener === registration && userId == streamId &&
                streamType == TrtcRoom.STREAM
            ) {
                reportRemoteVideo(userId, frame, listener)
            }
        }.also { result ->
            if (result < 0 && videoListener === registration) videoListener = null
        }
    }

    /**
     * Observes one publisher while leaving Tencent's audio playback enabled.
     */
    override fun setRemoteAudioFrameListener(streamId: String, listener: RtcRemoteAudioFrameListener?): Int {
        if (listener == null && audioListenerUser != streamId) return 0
        val sink = listener?.let { TrtcRemoteAudioSink(streamId, it) }
        cloud.setAudioFrameListener(sink)
        audioListenerUser = streamId.takeIf { sink != null }
        return 0
    }

    /**
     * Controls audio volume independently of publication and subscription.
     */
    override fun setRemoteAudioVolume(streamId: String, volume: Int): Int {
        cloud.setRemoteAudioVolume(streamId, volume)
        return 0
    }

    /**
     * Sets the active lease's event listener.
     */
    override fun setEventListener(listener: RtcEventListener?) {
        events = listener
    }

    /**
     * Sets the active lease's quality listener.
     */
    override fun setQualityListener(listener: RtcQualityListener?) {
        quality = listener
    }

    /**
     * Creates a room using the single native engine leased to the SDK.
     */
    override fun createRoom(roomId: String): RtcRoom? {
        if (activeRoom != null) return null
        return TrtcRoom(
            roomId = roomId,
            cloud = cloud,
            events = { events },
            quality = { quality },
            onDestroy = {
                activeRoom = null
                videoRenderer.unbind()
                videoListener?.let { setRemoteVideoFrameListener(it.first, null) }
                audioListenerUser?.let { setRemoteAudioFrameListener(it, null) }
            },
        ).also { activeRoom = it }
    }

    /**
     * Delivers a remote frame and reports its display dimensions to current consumers.
     *
     * @param userId The Tencent remote publisher.
     * @param frame The borrowed native I420 frame.
     * @param listener The current consumer of the remote stream.
     */
    private fun reportRemoteVideo(
        userId: String,
        frame: TRTCCloudDef.TRTCVideoFrame,
        listener: RtcRemoteVideoSink,
    ) {
        val pixels = TrtcRemoteVideoFrame.from(frame) ?: return
        try {
            listener.onFrame(pixels)
            listener.onFirstFrame(pixels.displayWidth, pixels.displayHeight)
            videoRenderer.display(userId, pixels)
        } catch (error: Exception) {
            listener.onError(trtcError("TRTC remote video frame processing failed", error))
        }
    }

    /**
     * Maps the original capture time to Tencent's clock without replacing the capture timestamp.
     *
     * @param captureUs The SDK capture time in monotonic microseconds.
     * @return The native media timestamp, in milliseconds.
     */
    private fun timestampMs(captureUs: Long): Long = (captureUs / 1_000L + ptsOffset).coerceAtLeast(0L)
}

/**
 * Creates a Tencent RTC error without including sensitive join credentials.
 *
 * @param message The operation description.
 * @param cause The original error when available.
 * @return The provider-independent RTC error.
 */
internal fun trtcError(message: String, cause: Throwable? = null): XmaxError =
    XmaxError(XmaxErrorCode.RTC_ERROR, message, cause = cause)
