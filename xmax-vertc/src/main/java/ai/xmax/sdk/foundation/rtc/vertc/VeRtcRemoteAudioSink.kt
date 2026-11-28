//
//  VeRtcRemoteAudioSink.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.rtc.vertc

import ai.xmax.sdk.foundation.rtc.RtcRemoteAudioFrame
import ai.xmax.sdk.foundation.rtc.RtcRemoteAudioFrameListener
import com.ss.bytertc.engine.IAudioFrameObserver
import com.ss.bytertc.engine.data.StreamInfo
import com.ss.bytertc.engine.utils.IAudioFrame

/**
 * Copies only the requested remote user's PCM from its native callback.
 *
 * @property room The owner identifying the current remote publication.
 * @property userId The remote publisher whose audio is being observed.
 * @property nativeStreamId The identifier of the publication that registered this observer.
 * @property listener The receiver of independently owned audio packets.
 */
internal class VeRtcRemoteAudioSink(
    private val room: VeRtcRoom,
    private val userId: String,
    private val nativeStreamId: String,
    private val listener: RtcRemoteAudioFrameListener,
) : IAudioFrameObserver {

    /**
     * Ignores local recording frames.
     */
    override fun onRecordAudioFrame(frame: IAudioFrame) = Unit

    /**
     * Ignores frames mixed for playback.
     */
    override fun onPlaybackAudioFrame(frame: IAudioFrame) = Unit

    /**
     * Ignores the combined capture and playback mix.
     */
    override fun onMixedAudioFrame(frame: IAudioFrame) = Unit

    /**
     * Ignores frames mixed for capture.
     */
    override fun onCaptureMixedAudioFrame(frame: IAudioFrame) = Unit

    /**
     * Copies each valid PCM packet and expresses its timestamp in milliseconds.
     *
     * @param streamId The native RTC stream identifier.
     * @param info The stream's room and publisher information.
     * @param frame The PCM frame borrowed for this callback.
     */
    override fun onRemoteUserAudioFrame(
        streamId: String,
        info: StreamInfo,
        frame: IAudioFrame,
    ) {
        if (streamId != nativeStreamId || !room.isAudioStream(
                streamId,
                info,
                userId,
            )
        ) return
        val sampleRate = frame.sample_rate().value()
        val channels = frame.channel().value()
        val size = frame.data_size()
        val source = frame.getDataBuffer().duplicate()
        if (channels !in 1..2 || sampleRate <= 0 || size <= 0 || size > source.remaining() ||
            size % (channels * Short.SIZE_BYTES) != 0
        ) return

        listener.onFrame(
            RtcRemoteAudioFrame(
                data = ByteArray(size).also(source::get),
                sampleRate = sampleRate,
                channels = channels,
                samplesPerChannel = size / (channels * Short.SIZE_BYTES),
                renderTimeMs = frame.timestamp_us().let { if (it < 0) -1 else it / 1_000L },
            ),
        )
    }
}
