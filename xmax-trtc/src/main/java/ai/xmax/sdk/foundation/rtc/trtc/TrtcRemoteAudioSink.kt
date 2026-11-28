//
//  TrtcRemoteAudioSink.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.rtc.trtc

import ai.xmax.sdk.foundation.rtc.RtcRemoteAudioFrame
import ai.xmax.sdk.foundation.rtc.RtcRemoteAudioFrameListener
import com.tencent.trtc.TRTCCloudDef.TRTCAudioFrame
import com.tencent.trtc.TRTCCloudListener

/**
 * Observes one publisher's decoded PCM while preserving the normal playback path.
 *
 * @property userId The remote Tencent RTC user to observe.
 * @property listener The SDK consumer of the copied PCM.
 */
internal class TrtcRemoteAudioSink(
    private val userId: String,
    private val listener: RtcRemoteAudioFrameListener,
) : TRTCCloudListener.TRTCAudioFrameListener {

    /**
     * Forwards a single publisher's audio and preserves its native render timestamp.
     */
    override fun onRemoteUserAudioFrame(frame: TRTCAudioFrame, userId: String) {
        if (userId != this.userId) return
        val data = frame.data?.copyOf() ?: ByteArray(0)
        val channels = frame.channel
        val samplesPerChannel = if (channels == 1 || channels == 2) data.size / (channels * 2) else 0
        listener.onFrame(RtcRemoteAudioFrame(data, frame.sampleRate, channels, samplesPerChannel, frame.timestamp))
    }

    /**
     * Local capture remains owned by Xmax.
     */
    override fun onCapturedAudioFrame(frame: TRTCAudioFrame) = Unit

    /**
     * The local encoded PCM is not observed.
     */
    override fun onLocalProcessedAudioFrame(frame: TRTCAudioFrame) = Unit

    /**
     * Mixed playback is not used for publisher-specific PCM.
     */
    override fun onMixedPlayAudioFrame(frame: TRTCAudioFrame) = Unit

    /**
     * Mixed input and output are not used for publisher-specific PCM.
     */
    override fun onMixedAllAudioFrame(frame: TRTCAudioFrame) = Unit

    /**
     * Local in-ear monitor PCM is not observed.
     */
    override fun onVoiceEarMonitorAudioFrame(frame: TRTCAudioFrame) = Unit
}
