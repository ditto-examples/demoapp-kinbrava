#include "rrraid.h"
#include <jni.h>
#include <cstring>

extern "C" JNIEXPORT jlong JNICALL Java_com_ditto_runeraid_rules_RaidRooms_create(JNIEnv* env, jobject,
                                                                                  jbyteArray balance,
                                                                                  jlong seed) {
    auto p = env->GetByteArrayElements(balance, nullptr);
    if (!p)
        return 0;
    auto room = rr_raid_create(reinterpret_cast<const char*>(p), env->GetArrayLength(balance), seed);
    env->ReleaseByteArrayElements(balance, p, JNI_ABORT);
    return reinterpret_cast<jlong>(room);
}
extern "C" JNIEXPORT void JNICALL Java_com_ditto_runeraid_rules_RaidRooms_release(JNIEnv*, jobject,
                                                                                  jlong room) {
    rr_raid_destroy(reinterpret_cast<rr_raid*>(room));
}
extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_ditto_runeraid_rules_NativeRaidRoom_send(JNIEnv* env, jobject owner, jbyteArray request) {
    static jfieldID handle = env->GetFieldID(env->GetObjectClass(owner), "handle", "J");
    auto room = reinterpret_cast<rr_raid*>(env->GetLongField(owner, handle));
    auto p = env->GetByteArrayElements(request, nullptr);
    if (!p)
        return nullptr;
    auto result = rr_raid_command(room, reinterpret_cast<const char*>(p), env->GetArrayLength(request));
    env->ReleaseByteArrayElements(request, p, JNI_ABORT);
    if (!result) {
        env->ThrowNew(env->FindClass("java/lang/OutOfMemoryError"), "Could not allocate Raid response");
        return nullptr;
    }
    auto length = static_cast<jsize>(std::strlen(result));
    auto bytes = env->NewByteArray(length);
    if (bytes)
        env->SetByteArrayRegion(bytes, 0, length, reinterpret_cast<const jbyte*>(result));
    rr_raid_free(result);
    return bytes;
}
