#include <jni.h>
#include <string>

extern "C" JNIEXPORT jstring JNICALL
Java_com_necromagik_purecam4_nativebridge_NativeBridge_stringFromJNI(
        JNIEnv* env,
        jobject /* this */) {
    return env->NewStringUTF("PureCamera v4 Native Engine Ready");
}