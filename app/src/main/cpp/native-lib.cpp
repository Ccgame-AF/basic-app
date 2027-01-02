#include <jni.h>

extern "C" JNIEXPORT jstring JNICALL
Java_com_example_basic_NativeCheck_hello(JNIEnv *env, jclass) {
    return env->NewStringUTF("native ok");
}
