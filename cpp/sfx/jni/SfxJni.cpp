// JNI for com.ditto.runeraid.sound.NativeSfx (android/core): Kotlin's way into the shared sound rules (rrsfx.h). Built
// into librrrules whenever its JNI adapters are (cpp/rules/CMakeLists.txt, ANDROID or RR_RULES_JNI), so the phone and
// the JVM tests load one native library. Copy-in, copy-out only: every rule lives in cpp/sfx.
//
// Safety: a zero handle reaches the C API as NULL (every rrsfx function is NULL-safe); a null String or IntArray reads
// as "" or empty; a failed JNI allocation returns null with the JVM's exception pending.
#include "rrsfx.h"

#include <jni.h>

#include <string>

#define JNI_SFX(name) Java_com_ditto_runeraid_sound_NativeSfx_##name

namespace {

// A jstring's modified UTF-8 for the call's duration; a null string (or a failed copy) reads as "".
class Utf {
  public:
    Utf(JNIEnv *env, jstring s) : env_(env), s_(s), p_(s ? env->GetStringUTFChars(s, nullptr) : nullptr) {}
    ~Utf() {
        if (p_)
            env_->ReleaseStringUTFChars(s_, p_);
    }
    Utf(const Utf &) = delete;
    Utf &operator=(const Utf &) = delete;
    const char *c_str() const { return p_ ? p_ : ""; }

  private:
    JNIEnv *env_;
    jstring s_;
    const char *p_;
};

rrsfx_raid_phone *phone(jlong h) { return reinterpret_cast<rrsfx_raid_phone *>(h); }
rrsfx_stings *stings(jlong h) { return reinterpret_cast<rrsfx_stings *>(h); }

// The cue id for a catalog index, or null for -1 (or any index outside the catalog).
jstring cueId(JNIEnv *env, int32_t index) {
    rrsfx_cue cue{};
    if (index < 0 || !rrsfx_cue_at(index, &cue) || !cue.id)
        return nullptr;
    return env->NewStringUTF(cue.id);
}

// Up to RRSFX_RAID_MAX_CUES moments as flat [kind, element, weakness(0|1), …] triples.
jintArray triples(JNIEnv *env, const rrsfx_raid_cue *cues, int32_t count) {
    if (count < 0)
        count = 0;
    if (count > RRSFX_RAID_MAX_CUES)
        count = RRSFX_RAID_MAX_CUES;
    jint flat[RRSFX_RAID_MAX_CUES * 3];
    for (int32_t i = 0; i < count; ++i) {
        flat[i * 3] = cues[i].kind;
        flat[i * 3 + 1] = cues[i].element;
        flat[i * 3 + 2] = cues[i].weakness ? 1 : 0;
    }
    jintArray out = env->NewIntArray(count * 3);
    if (out && count)
        env->SetIntArrayRegion(out, 0, count * 3, flat);
    return out;
}

jintArray ints(JNIEnv *env, const jint *values, jsize n) {
    jintArray out = env->NewIntArray(n);
    if (out && n)
        env->SetIntArrayRegion(out, 0, n, values);
    return out;
}

} // namespace

extern "C" {

JNIEXPORT jint JNICALL JNI_SFX(elementFrom)(JNIEnv *env, jobject, jstring name) {
    Utf n(env, name);
    return rrsfx_element_from(n.c_str());
}

JNIEXPORT jint JNICALL JNI_SFX(hostType)(JNIEnv *env, jobject, jstring name) {
    Utf n(env, name);
    return rrsfx_host_type(n.c_str());
}

JNIEXPORT jint JNICALL JNI_SFX(musicPlayer)(JNIEnv *, jobject, jint screen, jboolean raidFighting,
                                            jboolean tourneyMatch) {
    return rrsfx_music_player(screen, raidFighting, tourneyMatch);
}

JNIEXPORT jint JNICALL JNI_SFX(musicHost)(JNIEnv *, jobject, jboolean tournamentMode, jint booth,
                                          jboolean raidRunning) {
    return rrsfx_music_host(tournamentMode, booth, raidRunning);
}

JNIEXPORT jstring JNICALL JNI_SFX(arenaSting)(JNIEnv *env, jobject, jint outcome) {
    return cueId(env, rrsfx_arena_sting(outcome));
}

JNIEXPORT jlong JNICALL JNI_SFX(stingsNew)(JNIEnv *, jobject) { return reinterpret_cast<jlong>(rrsfx_stings_new()); }

JNIEXPORT void JNICALL JNI_SFX(stingsFree)(JNIEnv *, jobject, jlong h) { rrsfx_stings_free(stings(h)); }

JNIEXPORT jstring JNICALL JNI_SFX(stingsNext)(JNIEnv *env, jobject, jlong h, jstring tournament, jstring match,
                                              jboolean won) {
    Utf t(env, tournament);
    Utf m(env, match);
    return cueId(env, rrsfx_stings_next(stings(h), t.c_str(), m.c_str(), won));
}

JNIEXPORT jint JNICALL JNI_SFX(sliderStep)(JNIEnv *, jobject, jint value, jint delta) {
    return rrsfx_slider_step(value, delta);
}

JNIEXPORT jboolean JNICALL JNI_SFX(pctValid)(JNIEnv *, jobject, jint value) { return rrsfx_pct_valid(value); }

JNIEXPORT jint JNICALL JNI_SFX(parseOn)(JNIEnv *env, jobject, jstring raw) {
    if (!raw)
        return -1;
    Utf r(env, raw);
    return rrsfx_parse_on(r.c_str());
}

JNIEXPORT jint JNICALL JNI_SFX(parsePct)(JNIEnv *env, jobject, jstring raw) {
    if (!raw)
        return -1;
    Utf r(env, raw);
    return rrsfx_parse_pct(r.c_str());
}

JNIEXPORT jboolean JNICALL JNI_SFX(stingAudible)(JNIEnv *, jobject, jboolean on, jint master, jint music) {
    return rrsfx_sting_audible(on, master, music);
}

JNIEXPORT jstring JNICALL JNI_SFX(word)(JNIEnv *env, jobject, jint which) {
    return env->NewStringUTF(rrsfx_word(which));
}

JNIEXPORT jstring JNICALL JNI_SFX(row)(JNIEnv *env, jobject, jstring name, jint pct) {
    Utf n(env, name);
    const int32_t needed = rrsfx_row(n.c_str(), pct, nullptr, 0);
    if (needed < 0)
        return env->NewStringUTF("");
    std::string buf(static_cast<size_t>(needed) + 1, '\0');
    rrsfx_row(n.c_str(), pct, buf.data(), static_cast<int32_t>(buf.size()));
    return env->NewStringUTF(buf.c_str());
}

JNIEXPORT jintArray JNICALL JNI_SFX(defaults)(JNIEnv *env, jobject) {
    const jint values[] = {RRSFX_DEFAULT_MASTER, RRSFX_DEFAULT_MUSIC, RRSFX_DEFAULT_EFFECTS, RRSFX_SLIDER_STEP};
    return ints(env, values, 4);
}

JNIEXPORT jintArray JNICALL JNI_SFX(protoNumbers)(JNIEnv *env, jobject) {
    // Every RRSFX_PROTO_* in header order.
    const jint values[] = {
        RRSFX_PROTO_CAST_OK,        RRSFX_PROTO_CAST_NO_POWER,     RRSFX_PROTO_PHASE_LOBBY,
        RRSFX_PROTO_PHASE_ROOM,     RRSFX_PROTO_PHASE_DOORS,       RRSFX_PROTO_PHASE_BOSS,
        RRSFX_PROTO_PHASE_RESULTS,  RRSFX_PROTO_ROOM_KIND_BOSS,    RRSFX_PROTO_OUTCOME_DEFEAT,
        RRSFX_PROTO_OUTCOME_ENDED,  RRSFX_PROTO_OUTCOME_VICTORY,   RRSFX_PROTO_LIFE_UP,
        RRSFX_PROTO_LIFE_UNCONSCIOUS, RRSFX_PROTO_LIFE_DEAD,
    };
    return ints(env, values, static_cast<jsize>(sizeof(values) / sizeof(values[0])));
}

// ── The phone's Raid detector (rrsfx_raid_phone). Task 10's RaidSoundFeed drives it. ─────────────────────────────

JNIEXPORT jlong JNICALL JNI_SFX(phoneNew)(JNIEnv *, jobject) { return reinterpret_cast<jlong>(rrsfx_raid_phone_new()); }

JNIEXPORT void JNICALL JNI_SFX(phoneFree)(JNIEnv *, jobject, jlong h) { rrsfx_raid_phone_free(phone(h)); }

JNIEXPORT void JNICALL JNI_SFX(phoneReset)(JNIEnv *, jobject, jlong h) { rrsfx_raid_phone_reset(phone(h)); }

JNIEXPORT jintArray JNICALL JNI_SFX(phoneCast)(JNIEnv *env, jobject, jlong h, jint outcome, jint element,
                                               jboolean weakness, jint damage, jint kills, jlong nowMs) {
    rrsfx_raid_cue out[RRSFX_RAID_MAX_CUES];
    return triples(env, out, rrsfx_raid_phone_cast(phone(h), outcome, element, weakness, damage, kills, nowMs, out,
                                                   RRSFX_RAID_MAX_CUES));
}

JNIEXPORT jintArray JNICALL JNI_SFX(phoneHurt)(JNIEnv *env, jobject, jlong h, jint damage, jboolean protectedHit) {
    rrsfx_raid_cue out[RRSFX_RAID_MAX_CUES];
    return triples(env, out, rrsfx_raid_phone_hurt(phone(h), damage, protectedHit, out, RRSFX_RAID_MAX_CUES));
}

JNIEXPORT jintArray JNICALL JNI_SFX(phoneTargeted)(JNIEnv *env, jobject, jlong h) {
    rrsfx_raid_cue out[RRSFX_RAID_MAX_CUES];
    return triples(env, out, rrsfx_raid_phone_targeted(phone(h), out, RRSFX_RAID_MAX_CUES));
}

JNIEXPORT jintArray JNICALL JNI_SFX(phoneHealed)(JNIEnv *env, jobject, jlong h, jboolean mine, jint amount) {
    rrsfx_raid_cue out[RRSFX_RAID_MAX_CUES];
    return triples(env, out, rrsfx_raid_phone_healed(phone(h), mine, amount, out, RRSFX_RAID_MAX_CUES));
}

JNIEXPORT jintArray JNICALL JNI_SFX(phoneItem)(JNIEnv *env, jobject, jlong h, jboolean mine) {
    rrsfx_raid_cue out[RRSFX_RAID_MAX_CUES];
    return triples(env, out, rrsfx_raid_phone_item(phone(h), mine, out, RRSFX_RAID_MAX_CUES));
}

JNIEXPORT jintArray JNICALL JNI_SFX(phasePhone)(JNIEnv *env, jobject, jlong h, jint phase, jint roomIndex,
                                                jint roomKind, jint outcome) {
    rrsfx_raid_cue out[RRSFX_RAID_MAX_CUES];
    return triples(env, out,
                   rrsfx_raid_phone_phase(phone(h), phase, roomIndex, roomKind, outcome, out, RRSFX_RAID_MAX_CUES));
}

JNIEXPORT jintArray JNICALL JNI_SFX(phoneResults)(JNIEnv *env, jobject, jlong h, jint roomIndex) {
    rrsfx_raid_cue out[RRSFX_RAID_MAX_CUES];
    return triples(env, out, rrsfx_raid_phone_results(phone(h), roomIndex, out, RRSFX_RAID_MAX_CUES));
}

JNIEXPORT jintArray JNICALL JNI_SFX(phoneState)(JNIEnv *env, jobject, jlong h, jboolean enraged, jint myLife,
                                                jintArray hpPct, jlong nowMs) {
    // Copied out (at most RRSFX_MAX_MONSTERS; the rule ignores the rest) so no JVM array stays pinned during the call.
    jint hp[RRSFX_MAX_MONSTERS] = {};
    jsize n = hpPct ? env->GetArrayLength(hpPct) : 0;
    if (n > RRSFX_MAX_MONSTERS)
        n = RRSFX_MAX_MONSTERS;
    if (n > 0)
        env->GetIntArrayRegion(hpPct, 0, n, hp);
    static_assert(sizeof(jint) == sizeof(int32_t), "jint is int32_t");
    rrsfx_raid_cue out[RRSFX_RAID_MAX_CUES];
    return triples(env, out,
                   rrsfx_raid_phone_state(phone(h), enraged, myLife, reinterpret_cast<const int32_t *>(hp), n, nowMs,
                                          out, RRSFX_RAID_MAX_CUES));
}

} // extern "C"
