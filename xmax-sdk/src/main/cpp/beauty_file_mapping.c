//
//  beauty_file_mapping.c
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

#include <jni.h>
#include <sys/mman.h>

/** Maps a caller-owned file descriptor into a writable direct buffer. */
JNIEXPORT jobject JNICALL
Java_ai_xmax_sdk_render_video_beauty_RealtimeBeautyFileMapping_map(
    JNIEnv *env,
    jobject receiver,
    jint fd,
    jint size
) {
    (void) receiver;
    if (fd < 0 || size <= 0) return NULL;

    void *address = mmap(NULL, (size_t) size, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
    if (address == MAP_FAILED) return NULL;

    jobject buffer = (*env)->NewDirectByteBuffer(env, address, size);
    if (buffer == NULL) munmap(address, (size_t) size);
    return buffer;
}

/** Unmaps the full region represented by the original direct buffer. */
JNIEXPORT void JNICALL
Java_ai_xmax_sdk_render_video_beauty_RealtimeBeautyFileMapping_unmap(
    JNIEnv *env,
    jobject receiver,
    jobject buffer
) {
    (void) receiver;
    void *address = (*env)->GetDirectBufferAddress(env, buffer);
    const jlong size = (*env)->GetDirectBufferCapacity(env, buffer);
    if (address != NULL && size > 0) munmap(address, (size_t) size);
}
