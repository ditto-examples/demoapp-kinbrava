#include "rrgame.h"
#include <cstring>
#include <jni.h>
extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_ditto_runeraid_rules_GameRules_query(JNIEnv *env, jobject,
                                              jbyteArray request) {
  auto data = env->GetByteArrayElements(request, nullptr);
  if (!data)
    return nullptr;
  auto reply = rr_game_query(reinterpret_cast<const char *>(data),
                             env->GetArrayLength(request));
  env->ReleaseByteArrayElements(request, data, JNI_ABORT);
  if (!reply)
    return nullptr;
  auto n = static_cast<jsize>(std::strlen(reply));
  auto result = env->NewByteArray(n);
  if (result)
    env->SetByteArrayRegion(result, 0, n,
                            reinterpret_cast<const jbyte *>(reply));
  rr_game_free(reply);
  return result;
}
