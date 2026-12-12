#include <algorithm>
#include "rrarena_arrays.h"
#include <jni.h>
#include <cstdint>
#include <vector>

namespace {
rr_arena_hero *peer(JNIEnv *env, jobject owner) {
    static const jfieldID handle = env->GetFieldID(env->GetObjectClass(owner), "handle", "J");
    return reinterpret_cast<rr_arena_hero *>(env->GetLongField(owner, handle));
}
jintArray copy(JNIEnv *env, const int32_t *out, int len) {
    auto result = env->NewIntArray(len);
    if (result) env->SetIntArrayRegion(result, 0, len, out);
    return result;
}
}
extern "C" {
#define HERO(name) Java_com_ditto_runeraid_rules_NativeArenaHero_##name
JNIEXPORT jlong JNICALL Java_com_ditto_runeraid_rules_NativeHeroes_create(JNIEnv *env, jobject, jlongArray config,
        jlongArray cards, jintArray deck, jintArray weaknesses, jlong start) {
    try {
        std::vector<jlong> c(env->GetArrayLength(config)), a(env->GetArrayLength(cards));
        std::vector<jint> d(env->GetArrayLength(deck)), w(env->GetArrayLength(weaknesses));
        env->GetLongArrayRegion(config, 0, c.size(), c.data());
        env->GetLongArrayRegion(cards, 0, a.size(), a.data());
        env->GetIntArrayRegion(deck, 0, d.size(), d.data());
        env->GetIntArrayRegion(weaknesses, 0, w.size(), w.data());
        if (env->ExceptionCheck()) return 0;
        std::vector<int64_t> cv(c.begin(), c.end()), av(a.begin(), a.end());
        return reinterpret_cast<jlong>(rr_arena_from_arrays(cv.data(), cv.size(), av.data(), av.size(),
            d.data(), d.size(), w.data(), w.size(), start));
    } catch (...) { return 0; }
}
JNIEXPORT void JNICALL Java_com_ditto_runeraid_rules_NativeHeroes_release(JNIEnv *, jobject, jlong handle) {
    rr_arena_destroy(reinterpret_cast<rr_arena_hero *>(handle));
}
JNIEXPORT jint JNICALL HERO(hp)(JNIEnv *env, jobject owner) {
    return rr_arena_hp(peer(env, owner));
}
JNIEXPORT jint JNICALL HERO(damage)(JNIEnv *env, jobject owner) {
    return rr_arena_damage(peer(env, owner));
}
JNIEXPORT jint JNICALL HERO(weaknessHits)(JNIEnv *env, jobject owner) {
    return rr_arena_weakness_hits(peer(env, owner));
}
JNIEXPORT jint JNICALL HERO(attack)(JNIEnv *env, jobject owner, jint card) {
    return rr_arena_attack(peer(env, owner), card);
}
JNIEXPORT jint JNICALL HERO(cast)(JNIEnv *env, jobject owner, jint card, jlong now, jint payOnly) {
    return rr_arena_cast(peer(env, owner), card, now, payOnly);
}
JNIEXPORT jint JNICALL HERO(weakTo)(JNIEnv *env, jobject owner, jint card, jlong now) {
    return rr_arena_weak_to(peer(env, owner), card, now);
}
JNIEXPORT void JNICALL HERO(record)(JNIEnv *env, jobject owner, jint card, jint damage, jint weak, jint reflected, jlong now) {
    rr_arena_record_damage(peer(env, owner), card, damage, weak, reflected, now);
}
JNIEXPORT void JNICALL HERO(voidKnockout)(JNIEnv *env, jobject owner) {
    rr_arena_void_knockout(peer(env, owner));
}
JNIEXPORT void JNICALL HERO(voidBlow)(JNIEnv *env, jobject owner, jint damage, jint weak) {
    rr_arena_void_blow(peer(env, owner), damage, weak);
}
JNIEXPORT void JNICALL HERO(knockout)(JNIEnv *env, jobject owner, jlong now) {
    rr_arena_knockout(peer(env, owner), now);
}
JNIEXPORT jint JNICALL HERO(heal)(JNIEnv *env, jobject owner, jint pct, jlong now) {
    return rr_arena_heal(peer(env, owner), pct, now);
}
JNIEXPORT void JNICALL HERO(shield)(JNIEnv *env, jobject owner, jlong duration, jlong now) {
    rr_arena_shield(peer(env, owner), duration, now);
}
JNIEXPORT jint JNICALL HERO(gift)(JNIEnv *env, jobject owner, jint points, jlong now) {
    return rr_arena_gift(peer(env, owner), points, now);
}
JNIEXPORT jint JNICALL HERO(revive)(JNIEnv *env, jobject owner, jint pct, jlong now) {
    return rr_arena_revive(peer(env, owner), pct, now);
}
JNIEXPORT jint JNICALL HERO(tick)(JNIEnv *env, jobject owner, jlong now) {
    return rr_arena_tick(peer(env, owner), now);
}
JNIEXPORT jintArray JNICALL HERO(snapshot)(JNIEnv *env, jobject owner, jlong now) {
    int32_t out[11];
    rr_arena_view_fields(peer(env, owner), now, out);
    return copy(env, out, 11);
}
JNIEXPORT jintArray JNICALL HERO(land)(JNIEnv *env, jobject owner, jint card, jfloat multiplier, jlong now, jint weak) {
    int32_t out[5];
    rr_arena_hit_fields(peer(env, owner), card, multiplier, now, weak, out);
    return copy(env, out, 5);
}
JNIEXPORT jintArray JNICALL HERO(hand)(JNIEnv *env, jobject owner) {
    auto h = peer(env, owner);
    const int n = rr_arena_hand(h, nullptr, 0);
    auto result = env->NewIntArray(n);
    if (!result || !n) return result;
    auto p = env->GetIntArrayElements(result, nullptr);
    if (p) { rr_arena_hand(h, p, n); env->ReleaseIntArrayElements(result, p, 0); }
    return result;
}
}

#include "rrarena_room.h"
namespace {
rr_arena_room *room(JNIEnv *env, jobject owner) {
    static const jfieldID handle = env->GetFieldID(env->GetObjectClass(owner), "handle", "J");
    return reinterpret_cast<rr_arena_room *>(env->GetLongField(owner, handle));
}
jlongArray longs(JNIEnv *env, const int64_t *data, int size) {
    jlong values[16];
    for (int i = 0; i < size; ++i) values[i] = data[i];
    auto result = env->NewLongArray(size);
    if (result) env->SetLongArrayRegion(result, 0, size, values);
    return result;
}
}
extern "C" {
#define ROOM(name) Java_com_ditto_runeraid_rules_NativeArenaRoom_##name
JNIEXPORT jlong JNICALL Java_com_ditto_runeraid_rules_NativeRooms_create(JNIEnv *env, jobject, jobjectArray heroes, jlongArray config,
        jlongArray cards, jint bots, jlong start) {
    auto count = env->GetArrayLength(heroes);
    if ((count != 2 && count != 4) || env->GetArrayLength(config) != 4) return 0;
    rr_arena_hero *initial[4]{};
    for (int i = 0; i < count; ++i) initial[i] = peer(env, env->GetObjectArrayElement(heroes, i));
    try {
        jlong c[4]; env->GetLongArrayRegion(config, 0, 4, c);
        std::vector<jlong> a(env->GetArrayLength(cards));
        env->GetLongArrayRegion(cards, 0, a.size(), a.data());
        if (env->ExceptionCheck()) return 0;
        int64_t cv[]{c[0], c[1], c[2], c[3]};
        std::vector<int64_t> av(a.begin(), a.end());
        return reinterpret_cast<jlong>(rr_room_from_arrays(initial, count, cv, av.data(), av.size(), bots, start));
    } catch (...) { return 0; }
}
JNIEXPORT void JNICALL Java_com_ditto_runeraid_rules_NativeRooms_release(JNIEnv *, jobject, jlong handle) {
    rr_room_destroy(reinterpret_cast<rr_arena_room *>(handle));
}
JNIEXPORT jint JNICALL ROOM(cast)(JNIEnv *env, jobject owner, jint slot, jint card, jint target, jlong now) {
    return rr_room_direct_cast(room(env, owner), slot, card, target, now);
}
JNIEXPORT void JNICALL ROOM(tick)(JNIEnv *env, jobject owner, jlong now) {
    rr_room_tick(room(env, owner), now);
}
JNIEXPORT void JNICALL ROOM(forfeit)(JNIEnv *env, jobject owner, jint team, jlong now) {
    rr_room_forfeit(room(env, owner), team, now);
}
JNIEXPORT jint JNICALL ROOM(teamShare)(JNIEnv *env, jobject owner, jint team) {
    return rr_room_team_share(room(env, owner), team);
}
JNIEXPORT jint JNICALL ROOM(damage)(JNIEnv *env, jobject owner, jint slot) {
    return rr_room_damage(room(env, owner), slot);
}
JNIEXPORT jlong JNICALL ROOM(remaining)(JNIEnv *env, jobject owner) {
    return rr_room_remaining(room(env, owner));
}
JNIEXPORT jlongArray JNICALL ROOM(result)(JNIEnv *env, jobject owner) {
    int64_t out[4];
    rr_room_result_fields(room(env, owner), out);
    return longs(env, out, 4);
}
JNIEXPORT jlongArray JNICALL ROOM(nextEvent)(JNIEnv *env, jobject owner) {
    int64_t out[16];
    return rr_room_event_fields(room(env, owner), out) ? longs(env, out, 16) : nullptr;
}
JNIEXPORT jintArray JNICALL ROOM(view)(JNIEnv *env, jobject owner, jint slot, jlong now) {
    int32_t out[10];
    rr_room_view_fields(room(env, owner), slot, now, out);
    return copy(env, out, 10);
}
JNIEXPORT jintArray JNICALL ROOM(hand)(JNIEnv *env, jobject owner, jint slot) {
    auto r = room(env, owner);
    int count = rr_room_hand(r, slot, nullptr, 0);
    auto out = env->NewIntArray(count);
    if (!out || !count) return out;
    auto p = env->GetIntArrayElements(out, nullptr);
    if (p) { rr_room_hand(r, slot, p, count); env->ReleaseIntArrayElements(out, p, 0); }
    return out;
}
}

#include "rrarena_bot.h"
namespace {
rr_arena_bot *bot(JNIEnv *env, jobject owner) {
    static const jfieldID handle = env->GetFieldID(env->GetObjectClass(owner), "handle", "J");
    return reinterpret_cast<rr_arena_bot *>(env->GetLongField(owner, handle));
}
class BotInput {
    JNIEnv *env;
    jintArray input;
public:
    jint size;
    jint *data;
    BotInput(JNIEnv *env, jintArray input) : env(env), input(input), size(env->GetArrayLength(input)),
        data(size ? env->GetIntArrayElements(input, nullptr) : nullptr) {}
    ~BotInput() { if (data) env->ReleaseIntArrayElements(input, data, JNI_ABORT); }
};
}
extern "C" {
JNIEXPORT jlong JNICALL Java_com_ditto_runeraid_rules_NativeBots_create(JNIEnv *env, jobject, jintArray input, jint power, jint stale) {
    BotInput cards(env, input);
    return reinterpret_cast<jlong>(rr_bot_create(cards.data, cards.size, power, stale));
}
JNIEXPORT void JNICALL Java_com_ditto_runeraid_rules_NativeBots_release(JNIEnv *, jobject, jlong handle) {
    rr_bot_destroy(reinterpret_cast<rr_arena_bot *>(handle));
}
#define BOT(name) Java_com_ditto_runeraid_rules_NativeArenaBot_##name
JNIEXPORT jint JNICALL BOT(held)(JNIEnv *env, jobject owner, jint card) { return rr_bot_held(bot(env, owner), card); }
JNIEXPORT jint JNICALL BOT(tap)(JNIEnv *env, jobject owner, jint card) { return rr_bot_tap(bot(env, owner), card); }
JNIEXPORT jint JNICALL BOT(pick)(JNIEnv *env, jobject owner, jintArray views, jint slot, jintArray hand, jboolean solo) {
    BotInput v(env, views), h(env, hand);
    return rr_bot_pick(bot(env, owner), v.data, v.size / 6, slot, h.data, h.size, solo);
}
JNIEXPORT jint JNICALL BOT(target)(JNIEnv *env, jobject owner, jintArray views, jint slot, jint card) {
    BotInput v(env, views);
    return rr_bot_target(bot(env, owner), v.data, v.size / 6, slot, card);
}
}

#include "rrclaims.h"
extern "C" {
#define CLAIM(name) Java_com_ditto_runeraid_stats_NativeClaimCodes_##name
JNIEXPORT jstring JNICALL CLAIM(alphabet)(JNIEnv *env, jobject) { return env->NewStringUTF(rr_claim_alphabet()); }
JNIEXPORT jstring JNICALL CLAIM(salt)(JNIEnv *env, jobject) { return env->NewStringUTF(rr_claim_salt()); }
JNIEXPORT jint JNICALL CLAIM(rounds)(JNIEnv *, jobject) { return rr_claim_rounds(); }
JNIEXPORT jint JNICALL CLAIM(check)(JNIEnv *env, jobject, jstring text) {
    const char *input = env->GetStringUTFChars(text, nullptr);
    if (!input) return 0;
    int check = rr_claim_check(input, env->GetStringUTFLength(text));
    env->ReleaseStringUTFChars(text, input);
    return check;
}
JNIEXPORT jstring JNICALL CLAIM(body)(JNIEnv *env, jobject, jstring text) {
    const char *input = env->GetStringUTFChars(text, nullptr);
    if (!input) return nullptr;
    char output[12];
    int ok = rr_claim_body(input, env->GetStringUTFLength(text), output);
    env->ReleaseStringUTFChars(text, input);
    return ok ? env->NewStringUTF(output) : nullptr;
}
JNIEXPORT jstring JNICALL CLAIM(draw)(JNIEnv *env, jobject, jbyteArray entropy) {
    auto input = env->GetByteArrayElements(entropy, nullptr);
    if (!input) return nullptr;
    char output[17];
    int ok = rr_claim_draw(reinterpret_cast<const uint8_t *>(input), env->GetArrayLength(entropy), output);
    env->ReleaseByteArrayElements(entropy, input, JNI_ABORT);
    return ok ? env->NewStringUTF(output) : nullptr;
}
}

#include "rrrecords.h"
#include <cstring>
extern "C" JNIEXPORT jbyteArray JNICALL Java_com_ditto_runeraid_stats_NativeRecords_query(
        JNIEnv *env, jobject, jbyteArray request) {
    auto input = env->GetByteArrayElements(request, nullptr);
    if (!input) return nullptr;
    auto reply = rr_records_query(reinterpret_cast<const char *>(input), env->GetArrayLength(request));
    env->ReleaseByteArrayElements(request, input, JNI_ABORT);
    if (!reply) return nullptr;
    size_t length = std::strlen(reply);
    auto result = env->NewByteArray(static_cast<jsize>(length));
    if (result) env->SetByteArrayRegion(result,0,static_cast<jsize>(length),reinterpret_cast<const jbyte*>(reply));
    rr_records_free(reply);
    return result;
}

#include "rrarena_clock.h"
extern "C" {
#define CLOCK(name) Java_com_ditto_runeraid_rules_NativePeerClock_##name
JNIEXPORT jlongArray JNICALL CLOCK(clock)(JNIEnv *env,jobject,jint merge,jlong prev,jint count,jlong remote,jint rc,jlong now) {
    int64_t fields[2];
    rr_clock_fields(merge,prev,count,remote,rc,now,fields);
    jlong result[]{fields[0],fields[1]};
    auto out = env->NewLongArray(2);
    if (out) env->SetLongArrayRegion(out,0,2,result);
    return out;
}
JNIEXPORT jint JNICALL CLOCK(result)(JNIEnv*,jobject,jlong ms,jint counter,jint dead,jint hp,jlong remote,jint rc,jint rd,jint rh,jint small) {
    return rr_result_fields(ms,counter,dead,hp,remote,rc,rd,rh,small);
}
JNIEXPORT jint JNICALL CLOCK(decide)(JNIEnv *env,jobject,jlong agreed,jlong offset,jint known,jlong now,jint owner,jlong waited,jlongArray out) {
    int64_t local = 0;
    auto result = rr_start_decide(agreed,offset,known,now,owner,waited,&local);
    jlong target = local;
    env->SetLongArrayRegion(out,0,1,&target);
    return result;
}
JNIEXPORT jint JNICALL CLOCK(start)(JNIEnv *env,jobject,jlongArray state,jint op,jlong now,jlong agreed,jlong offset,jint known) {
    int64_t fields[11];
    jlong input[11];
    env->GetLongArrayRegion(state,0,11,input);
    if (env->ExceptionCheck()) return 0;
    std::copy_n(input,11,fields);
    auto result = rr_start_fields(fields,op,now,agreed,offset,known);
    std::copy_n(fields,11,input);
    env->SetLongArrayRegion(state,0,11,input);
    return result;
}
}

#include "rrarena_witness.h"
namespace {
rr_arena_witness *witness(JNIEnv *env, jobject owner) {
    static const jfieldID field = env->GetFieldID(env->GetObjectClass(owner), "handle", "J");
    return reinterpret_cast<rr_arena_witness *>(env->GetLongField(owner, field));
}
}
extern "C" {
JNIEXPORT jlong JNICALL Java_com_ditto_runeraid_rules_WitnessHandles_create(JNIEnv *env,jobject,jobject hero) {
    return reinterpret_cast<jlong>(rr_witness_create(peer(env,hero)));
}
JNIEXPORT void JNICALL Java_com_ditto_runeraid_rules_WitnessHandles_release(JNIEnv*,jobject,jlong handle) {
    rr_witness_destroy(reinterpret_cast<rr_arena_witness*>(handle));
}
#define WITNESS(name) Java_com_ditto_runeraid_rules_NativeWitness_##name
JNIEXPORT jboolean JNICALL WITNESS(verified)(JNIEnv *env,jobject obj) { return rr_witness_verified(witness(env,obj)); }
JNIEXPORT jstring JNICALL WITNESS(dispute)(JNIEnv *env,jobject obj) {
    const char *msg = rr_witness_dispute(witness(env,obj));
    return msg ? env->NewStringUTF(msg) : nullptr;
}
JNIEXPORT void JNICALL WITNESS(sent)(JNIEnv *env,jobject obj,jint id,jint card,jfloat mult,jlong now) {
    rr_witness_sent(witness(env,obj),id,card,mult,now);
}
JNIEXPORT void JNICALL WITNESS(answered)(JNIEnv *env,jobject obj,jint id,jint damage,jboolean weak,jint reflected,jlong now) {
    rr_witness_answered(witness(env,obj),id,{damage,weak,0,0,reflected},now);
}
JNIEXPORT void JNICALL WITNESS(cast)(JNIEnv *env,jobject obj,jint seq,jlong at,jint id,jint card,jlong now) {
    rr_witness_cast(witness(env,obj),seq,at,id,card,now);
}
JNIEXPORT jintArray JNICALL WITNESS(took)(JNIEnv *env,jobject obj,jint seq,jlong at,jint id,jint damage,jboolean weak,jboolean ko,jboolean blocked,jint reflected,jlong now) {
    const auto r = rr_witness_took(witness(env,obj),seq,at,id,{damage,weak,ko,blocked,reflected},now);
    const int32_t fields[]{r.damage,r.weak,r.knocked_out,r.blocked,r.reflected};
    return copy(env,fields,5);
}
JNIEXPORT void JNICALL WITNESS(record)(JNIEnv *env,jobject obj,jint seq,jlong at,jint id,jlong now) {
    rr_witness_record(witness(env,obj),seq,at,id,now);
}
JNIEXPORT jlongArray JNICALL WITNESS(end)(JNIEnv *env,jobject obj,jint seq,jlong at,jboolean dead,jlong ms,jint count,jint hp,jlong now,jlong offset,jboolean known) {
    const auto r = rr_witness_end(witness(env,obj),seq,at,{{ms,count},dead,hp},now,offset,known);
    const jlong fields[]{r.stamp.ms,r.stamp.counter,r.dead,r.hp_per_mille};
    auto out = env->NewLongArray(4);
    if (out) env->SetLongArrayRegion(out,0,4,fields);
    return out;
}
JNIEXPORT jlong JNICALL WITNESS(replayAt)(JNIEnv *env,jobject obj,jlong at) { return rr_witness_replay_at(witness(env,obj),at); }
}
