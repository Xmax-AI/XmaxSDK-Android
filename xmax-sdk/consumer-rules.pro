# JNI entry points use the class and method names exported by libxmax_yuv.so.
-keep class ai.xmax.sdk.media.video.NativeYuv420Converter {
    native <methods>;
}

# Volcengine RTC is an optional runtime dependency selected by the session.
-dontwarn com.ss.bytertc.**

# Tencent RTC is an optional runtime dependency selected by the session.
-dontwarn com.tencent.trtc.**
-dontwarn com.tencent.rtmp.ui.**
