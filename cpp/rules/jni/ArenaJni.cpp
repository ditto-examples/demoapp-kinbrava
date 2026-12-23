#include <algorithm>
#include "rrarena_arrays.h"
#include "rrgame.h"
#include <string>
#include <jni.h>
#include <cstdint>
#include <vector>

namespace {
std::string utf8(JNIEnv *env, jbyteArray bytes) {
    auto size = env->GetArrayLength(bytes);
    std::string value(size, '\0');
    if (size) env->GetByteArrayRegion(bytes, 0, size, reinterpret_cast<jbyte *>(value.data()));
    return value;
}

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
JNIEXPORT jlong JNICALL Java_com_ditto_runeraid_rules_NativeHeroes_create(JNIEnv *env, jobject,
        jbyteArray config, jbyteArray class_id, jbyteArray deck, jlong start) {
    try {
        auto balance = utf8(env, config), id = utf8(env, class_id), order = utf8(env, deck);
        if (env->ExceptionCheck()) return 0;
        return reinterpret_cast<jlong>(rr_game_hero(balance.data(), static_cast<int32_t>(balance.size()),
                                                     id.c_str(), start, order.c_str()));
    } catch (const std::bad_alloc &) {
        env->ThrowNew(env->FindClass("java/lang/OutOfMemoryError"), "Creating Arena rules");
        return 0;
    }
}
JNIEXPORT void JNICALL Java_com_ditto_runeraid_rules_NativeHeroes_release(JNIEnv *, jobject, jlong handle) {
    rr_arena_destroy(reinterpret_cast<rr_arena_hero *>(handle));
}
JNIEXPORT void JNICALL HERO(seal)(JNIEnv *env, jobject owner, jlong now) {
    rr_arena_seal(peer(env, owner), now);
}
JNIEXPORT jboolean JNICALL HERO(acceptsRegen)(JNIEnv *env, jobject owner, jint card) {
    return rr_arena_accepts_regen(peer(env, owner), card);
}
JNIEXPORT jstring JNICALL HERO(refusal)(JNIEnv *env, jobject owner, jint card, jlong now) {
    const char *reason = rr_arena_refusal(peer(env, owner), card, now);
    return *reason ? env->NewStringUTF(reason) : nullptr;
}
JNIEXPORT jstring JNICALL HERO(effects)(JNIEnv *env, jobject owner, jlong now) {
    return env->NewStringUTF(rr_arena_effects(peer(env, owner), now));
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
JNIEXPORT jlong JNICALL Java_com_ditto_runeraid_rules_NativeRooms_create(JNIEnv *env, jobject,
        jbyteArray config, jbyteArray class_ids, jint bots, jlong start) {
    try {
        auto balance = utf8(env, config), classes = utf8(env, class_ids);
        if (env->ExceptionCheck()) return 0;
        return reinterpret_cast<jlong>(rr_game_arena_room(balance.data(), static_cast<int32_t>(balance.size()),
                                                           classes.c_str(), start, static_cast<uint32_t>(bots)));
    } catch (const std::bad_alloc &) {
        env->ThrowNew(env->FindClass("java/lang/OutOfMemoryError"), "Creating Arena rules");
        return 0;
    }
}
JNIEXPORT void JNICALL Java_com_ditto_runeraid_rules_NativeRooms_release(JNIEnv *, jobject, jlong handle) {
    rr_room_destroy(reinterpret_cast<rr_arena_room *>(handle));
}
JNIEXPORT jint JNICALL ROOM(cast)(JNIEnv *env, jobject owner, jint slot, jint card, jint target, jlong now) {
    return rr_room_direct_cast(room(env, owner), slot, card, target, now);
}
JNIEXPORT jint JNICALL ROOM(matchCast)(JNIEnv *env, jobject owner, jint slot, jint card, jint target, jlong now) {
    return rr_room_cast(room(env, owner), slot, card, target, now);
}
JNIEXPORT void JNICALL ROOM(forfeitSlot)(JNIEnv *env, jobject owner, jint slot, jlong now) {
    rr_room_forfeit_slot(room(env, owner), slot, now);
}
JNIEXPORT void JNICALL ROOM(tick)(JNIEnv *env, jobject owner, jlong now) {
    rr_room_tick(room(env, owner), now);
}
JNIEXPORT void JNICALL ROOM(forfeit)(JNIEnv *env, jobject owner, jint team, jlong now) {
    rr_room_forfeit(room(env, owner), team, now);
}
JNIEXPORT jint JNICALL ROOM(team)(JNIEnv *env, jobject owner, jint slot) {
    return rr_room_team_of(room(env, owner), slot);
}
JNIEXPORT jint JNICALL ROOM(partner)(JNIEnv *env, jobject owner, jint slot) {
    return rr_room_partner_of(room(env, owner), slot);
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
JNIEXPORT jboolean JNICALL ROOM(acceptsRegen)(JNIEnv *env, jobject owner, jint slot, jint card) {
    return rr_room_accepts_regen(room(env, owner), slot, card);
}
JNIEXPORT jstring JNICALL ROOM(effects)(JNIEnv *env, jobject owner, jint slot, jlong now) {
    return env->NewStringUTF(rr_room_effects(room(env, owner), slot, now));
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
JNIEXPORT jlong JNICALL Java_com_ditto_runeraid_rules_NativeBots_create(JNIEnv *env, jobject,
        jbyteArray config, jint stale) {
    try {
        auto balance = utf8(env, config);
        if (env->ExceptionCheck()) return 0;
        return reinterpret_cast<jlong>(rr_game_arena_bot(balance.data(), static_cast<int32_t>(balance.size()), stale));
    } catch (const std::bad_alloc &) {
        env->ThrowNew(env->FindClass("java/lang/OutOfMemoryError"), "Creating Arena rules");
        return 0;
    }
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
    int ok = rr_claim_parse(input, env->GetStringUTFLength(text), output);
    env->ReleaseStringUTFChars(text, input);
    return ok ? env->NewStringUTF(output) : nullptr;
}
JNIEXPORT jstring JNICALL CLAIM(display)(JNIEnv *env,jobject,jstring text) {
    const char *input=env->GetStringUTFChars(text,nullptr);
    if (!input) return nullptr;
    char out[17];
    auto ok=rr_claim_display(input,env->GetStringUTFLength(text),out);
    env->ReleaseStringUTFChars(text,input);
    return ok ? env->NewStringUTF(out) : nullptr;
}
JNIEXPORT jstring JNICALL CLAIM(digest)(JNIEnv *env,jobject,jstring text) {
    const char *input=env->GetStringUTFChars(text,nullptr);
    if (!input) return nullptr;
    char hex[65];
    auto ok=rr_claim_digest(input,env->GetStringUTFLength(text),hex);
    env->ReleaseStringUTFChars(text,input);
    return ok ? env->NewStringUTF(hex) : nullptr;
}
JNIEXPORT jstring JNICALL CLAIM(hashBytes)(JNIEnv *env,jobject,jbyteArray bytes,jint rounds) {
    auto *data=env->GetByteArrayElements(bytes,nullptr);
    if (!data) return nullptr;
    char hex[65];
    auto ok=rr_sha256_hex(reinterpret_cast<const uint8_t*>(data),env->GetArrayLength(bytes),rounds,hex);
    env->ReleaseByteArrayElements(bytes,data,JNI_ABORT);
    return ok ? env->NewStringUTF(hex) : nullptr;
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
JNIEXPORT jlongArray JNICALL CLOCK(stamp)(JNIEnv *env, jobject, jint mode, jlong ms, jint counter, jlong now, jlong window) {
    rr_stamp stamp = mode == 0 ? rr_stamp_wire(ms, counter) : rr_stamp_limit({ms, counter}, now, window, mode == 2);
    jlong fields[]{stamp.ms, stamp.counter};
    auto out = env->NewLongArray(2);
    if (out) env->SetLongArrayRegion(out, 0, 2, fields);
    return out;
}
JNIEXPORT jint JNICALL CLOCK(compare)(JNIEnv *, jobject, jlong ms, jint counter, jlong other_ms, jint other_counter) {
    return rr_stamp_compare({ms, counter}, {other_ms, other_counter});
}
JNIEXPORT jlong JNICALL CLOCK(offset)(JNIEnv *env, jobject, jlongArray state, jboolean add, jlong now, jint rtt, jlong responder) {
    jlong input[RR_OFFSET_FIELDS];
    int64_t samples[RR_OFFSET_FIELDS], result = INT64_MIN;
    env->GetLongArrayRegion(state, 0, RR_OFFSET_FIELDS, input);
    if (env->ExceptionCheck()) return result;
    std::copy_n(input, RR_OFFSET_FIELDS, samples);
    if (add) {
        rr_offset_add(samples, now, rtt, responder);
        std::copy_n(samples, RR_OFFSET_FIELDS, input);
        env->SetLongArrayRegion(state, 0, RR_OFFSET_FIELDS, input);
    }
    rr_offset_best(samples, &result);
    return result;
}
JNIEXPORT jint JNICALL CLOCK(endStatus)(JNIEnv *, jobject, jboolean mine, jboolean theirs, jlong since, jlong now) {
    return rr_end_status(mine, theirs, since, now);
}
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

#include "rrreplay.h"
extern "C" {
#define REPLAY(name) Java_com_ditto_runeraid_replay_ReplayNative_##name

JNIEXPORT jobjectArray JNICALL REPLAY(cardIds)(JNIEnv *env, jobject) {
    const auto count = rr_replay_card_count();
    auto type = env->FindClass("java/lang/String");
    if (!type) return nullptr;
    auto out = env->NewObjectArray(count, type, nullptr);
    if (!out) return nullptr;
    for (int i = 0; i < count; ++i) {
        auto id = env->NewStringUTF(rr_replay_card(i));
        if (!id) return nullptr;
        env->SetObjectArrayElement(out, i, id);
        env->DeleteLocalRef(id);
    }
    return out;
}
JNIEXPORT jintArray JNICALL REPLAY(schedule)(JNIEnv *env, jobject) {
    std::vector<jint> fields;
    for (int i = 0; i < rr_replay_event_count(); ++i) {
        const auto e = rr_replay_event_at(i);
        fields.insert(fields.end(), {e.at_ms, e.opponent, e.cast, e.card_index});
    }
    return copy(env, fields.data(), static_cast<jsize>(fields.size()));
}
JNIEXPORT jboolean JNICALL REPLAY(supported)(JNIEnv *, jobject, jint version, jlong match_ms) {
    return rr_replay_supported(version, match_ms);
}
JNIEXPORT jintArray JNICALL REPLAY(advance)(JNIEnv *env, jobject, jobject local, jobject opponent,
                                            jlongArray state, jlong start, jlong elapsed, jintArray wire_ids) {
    try {
        jlong fields[4];
        env->GetLongArrayRegion(state, 0, 4, fields);
        if (env->ExceptionCheck()) return nullptr;
        rr_replay_cursor cursor{int32_t(fields[0]), int32_t(fields[1]), fields[2], fields[3]};
        std::vector<jint> ids(env->GetArrayLength(wire_ids));
        env->GetIntArrayRegion(wire_ids, 0, static_cast<jsize>(ids.size()), ids.data());
        if (env->ExceptionCheck()) return nullptr;
        std::vector<rr_replay_applied> changes(rr_replay_event_count());
        int n = rr_replay_advance(&cursor, peer(env, local), peer(env, opponent), start, elapsed, ids.data(),
                                  static_cast<int>(ids.size()), changes.data(), static_cast<int>(changes.size()));
        if (n < 0) {
            env->ThrowNew(env->FindClass("java/lang/IllegalArgumentException"),
                          n == -2 ? "The replay hero cannot cast its scripted card" : "Invalid replay time or state");
            return nullptr;
        }
        const jlong updated[]{cursor.next, cursor.result, cursor.elapsed, cursor.finished};
        env->SetLongArrayRegion(state, 0, 4, updated);
        if (env->ExceptionCheck()) return nullptr;
        std::vector<jint> applied;
        applied.reserve(7 * n);
        for (int i = 0; i < n; ++i) {
            const auto &c = changes[i];
            applied.insert(applied.end(), {c.event_index, c.attack, c.hit.damage, c.hit.weak, c.hit.knocked_out,
                                          c.hit.blocked, c.hit.reflected});
        }
        return copy(env, applied.data(), static_cast<jsize>(applied.size()));
    } catch (const std::bad_alloc &) {
        env->ThrowNew(env->FindClass("java/lang/OutOfMemoryError"), "Allocating Arena replay frame");
        return nullptr;
    }
}
}

#include "rrscalars.h"
extern "C" {
#define SCALAR(name) Java_com_ditto_runeraid_rules_NativeScalars_##name
JNIEXPORT jlong JNICALL SCALAR(range)(JNIEnv *env, jobject, jlongArray state, jlong from, jlong to) {
    jlong bits = 0;
    env->GetLongArrayRegion(state, 0, 1, &bits);
    if (env->ExceptionCheck()) return 0;
    uint64_t seed = static_cast<uint64_t>(bits);
    auto value = rr_random_range(&seed, from, to);
    bits = static_cast<jlong>(seed);
    env->SetLongArrayRegion(state, 0, 1, &bits);
    return value;
}
JNIEXPORT jdouble JNICALL SCALAR(unit)(JNIEnv *env, jobject, jlongArray state) {
    jlong bits = 0;
    env->GetLongArrayRegion(state, 0, 1, &bits);
    if (env->ExceptionCheck()) return 0;
    uint64_t seed = static_cast<uint64_t>(bits);
    auto value = rr_random_unit(&seed);
    bits = static_cast<jlong>(seed);
    env->SetLongArrayRegion(state, 0, 1, &bits);
    return value;
}
JNIEXPORT jint JNICALL SCALAR(available)(JNIEnv *, jobject, jint power, jlong at, jint cap, jint refill, jlong now) {
    return rr_power_available(power, at, cap, refill, now);
}
JNIEXPORT jint JNICALL SCALAR(spend)(JNIEnv *, jobject, jint power, jint cost) { return rr_power_spend(power, cost); }
JNIEXPORT jint JNICALL SCALAR(gain)(JNIEnv *, jobject, jint power, jint cap, jint points) {
    return rr_power_gain(power, cap, points);
}
}

#ifndef __ANDROID__
// Run the simulation clock next to the production room and bot. A 64 x 64
// grid otherwise crosses JNI billions of times. Only the JVM tests call this.
// ArenaSimTest compares the complete result to the step-by-step Kotlin driver.
#include "rrscalars.h"
#include <array>
extern "C" JNIEXPORT jintArray JNICALL
Java_com_ditto_runeraid_bot_ArenaSim_runTeam(JNIEnv* env, jobject, jobject owner,
        jobjectArray players, jlong seed, jint step, jint beat, jint spread, jint tempo,
        jint low, jint high) {
    auto* r = room(env, owner);
    if (env->GetArrayLength(players) != 4 || step <= 0 || beat <= spread + tempo ||
        low < 0 || high < low || rr_room_partner_of(r, 0) != 1) return nullptr;
    uint64_t orderSeed = seed, timing = seed ^ 0x5EEDCA57LL;
    std::array<int, 4> order{0, 1, 2, 3};
    struct Player {
        rr_arena_bot* agent;
        int64_t mean, ready = 0, due = -1;
        int samples = 0, dead = 0;
    };
    Player seats[4]{};
    for (int i = 0; i < 4; ++i) {
        seats[i].agent = bot(env, env->GetObjectArrayElement(players, i));
        seats[i].mean = beat + (tempo ? rr_random_range(&timing, -tempo, tempo) : 0);
    }
    // First eight fields hold per-seat sample and dead-slot totals.
    // The remaining pairs are successful casts in order (slot, wire id).
    std::vector<int32_t> out(8);
    const auto end = rr_room_remaining(r);
    for (int64_t t = 0;; t = std::min(end, t + step)) {
        rr_room_tick(r, t);
        if (rr_room_result_of(r).ended) break;
        for (int i = 3; i > 0; --i)
            std::swap(order[i], order[rr_random_range(&orderSeed, 0, i)]);
        for (int i : order) {
            auto& p = seats[i];
            if (t < p.ready || rr_room_view(r, i, t).hp == 0) continue;
            int32_t fields[24];
            for (int j = 0; j < 4; ++j) {
                auto v = rr_room_view(r, j, t);
                int32_t info[]{v.hp * 1000 / v.max_hp,
                    i / 2 == j / 2 ? v.power_milli : 0, v.glowing ? v.weakness : -1,
                    v.hp == 0, v.shielded, rr_room_guarded(r, j)};
                std::copy_n(info, 6, fields + j * 6);
            }
            int32_t hand[4];
            if (rr_room_hand(r, i, hand, 4) != 4) return nullptr;
            ++p.samples;
            const bool down = fields[(i ^ 1) * 6 + 3];
            for (auto id : hand) {
                const int aim = rr_bot_tap(p.agent, id);
                if (down ? aim == 1 : aim == 2) ++p.dead;
            }
            auto legal = std::remove_if(hand, hand + 4, [&](int id) {
                return !rr_room_accepts_regen(r, i, id);
            });
            int id = rr_bot_pick(p.agent, fields, 4, i, hand, int(legal - hand), 0);
            int aim = id < 0 ? -1 : rr_bot_target(p.agent, fields, 4, i, id);
            if (aim < 0) { p.due = -1; continue; }
            if (p.due < 0) p.due = t + rr_random_range(&timing, low, high);
            if (t < p.due) continue;
            p.due = -1;
            p.ready = t + p.mean + (spread ? rr_random_range(&timing, -spread, spread) : 0);
            if (rr_room_cast(r, i, id, aim, t) == RR_CAST_OK) {
                out.push_back(i);
                out.push_back(id);
            }
            if (rr_room_result_of(r).ended) break;
        }
    }
    for (int i = 0; i < 4; ++i) {
        out[2*i] = seats[i].samples;
        out[2*i+1] = seats[i].dead;
    }
    return copy(env, out.data(), int(out.size()));
}
#endif
