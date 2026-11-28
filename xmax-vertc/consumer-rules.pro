# The core SDK constructs this entry point by name.
-keep class ai.xmax.sdk.foundation.rtc.vertc.RtcFactory {
    public <init>();
}

# VeRTC checks for HONOR's optional hardware earback API before using it.
-dontwarn com.hihonor.android.magicx.media.audio.interfaces.**
