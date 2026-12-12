#include "rrraid_bot.h"
#include <jni.h>
#include <vector>

#define JNI_BOT(name) Java_com_ditto_runeraid_bot_NativeRaidBots_##name
extern "C" JNIEXPORT jfloat JNICALL Java_com_ditto_runeraid_bot_NativeRaidBots_wobble(JNIEnv *, jobject, jint seed, jfloat progress) {
    return rr_raid_bot_wobble(seed, progress);
}
extern "C" JNIEXPORT jlong JNICALL JNI_BOT(create)(JNIEnv *env, jobject, jbyteArray balance, jint skill, jstring hero,
                                                   jlong seed, jboolean perfect, jboolean player) {
    const char *id = env->GetStringUTFChars(hero, nullptr);
    if (!id)
        return 0;
    jbyte *json = env->GetByteArrayElements(balance, nullptr);
    auto bot = json ? rr_raid_bot_create(reinterpret_cast<const char *>(json), env->GetArrayLength(balance), skill, id,
                                         seed, perfect, player)
                    : nullptr;
    if (json)
        env->ReleaseByteArrayElements(balance, json, JNI_ABORT);
    env->ReleaseStringUTFChars(hero, id);
    return reinterpret_cast<jlong>(bot);
}
extern "C" JNIEXPORT void JNICALL JNI_BOT(release)(JNIEnv *, jobject, jlong handle) {
    rr_raid_bot_destroy(reinterpret_cast<rr_raid_bot *>(handle));
}
// Receiver is the owner of the native handle, kept reachable for the duration of this call.
extern "C" JNIEXPORT jlongArray JNICALL Java_com_ditto_runeraid_bot_NativeRaidBot_step(JNIEnv *env, jobject owner,
                                                                                       jint op, jlong now, jlong a,
                                                                                       jlong b, jlong c,
                                                                                       jlongArray fields) {
    static_assert(sizeof(int64_t) == sizeof(jlong));
    static jfieldID handle = env->GetFieldID(env->GetObjectClass(owner), "handle", "J");
    const auto length = env->GetArrayLength(fields);
    auto *input = length ? env->GetLongArrayElements(fields, nullptr) : nullptr;
    if (length && !input)
        return nullptr;
    int32_t count = 0;
    const auto *out = rr_raid_bot_step(reinterpret_cast<rr_raid_bot *>(env->GetLongField(owner, handle)), op, now, a, b,
                                       c, reinterpret_cast<const int64_t *>(input), length, &count);
    if (input)
        env->ReleaseLongArrayElements(fields, input, JNI_ABORT);
    if (count < 0) {
        env->ThrowNew(env->FindClass("java/lang/IllegalArgumentException"), "Invalid Raid bot operation");
        return nullptr;
    }
    auto result = env->NewLongArray(count);
    if (count && result)
        env->SetLongArrayRegion(result, 0, count, reinterpret_cast<const jlong *>(out));
    return result;
}
