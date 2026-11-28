# JNI entry points use the class and method names exported by libxmax_yuv.so.
-keep class ai.xmax.sdk.media.video.NativeYuv420Converter {
    native <methods>;
}

-keep class ai.xmax.sdk.render.video.beauty.RealtimeBeautyFileMapping {
    native <methods>;
}
