// Input -> effect events. One rule per source; every platform maps the same way.
#include "rrfx/Fx.h"
#include "rrfx/Words.h"

namespace rrfx {
namespace {
Event make(const Input& in, Kind kind, int actor, int target) {
    Event e;
    e.seq = in.seq;
    e.kind = kind;
    e.actor = actor;
    e.target = target;
    e.element = in.element;
    return e;
}

std::string plusAmount(int n) { return "+" + groupedInt(n); }

void selfCast(const Input& in, std::vector<Event>& out) {
    Event e = make(in, Kind::Cast, in.caster, in.caster);
    e.label = in.label.empty() ? std::string() : in.label + "!";
    out.push_back(std::move(e));
}

void arenaHit(const Input& in, std::vector<Event>& out) {
    if (in.blocked) {
        out.push_back(make(in, Kind::Block, in.caster, in.target));
        return;
    }
    Event e = make(in, Kind::Hit, in.caster, in.target);
    e.amount = in.amount;
    e.weakness = in.weakness;
    e.siphon = in.siphon;
    e.reflected = in.reflected;
    out.push_back(std::move(e));
    if (in.knockedOut) out.push_back(make(in, Kind::KnockOut, in.caster, in.target));
}

void tourneyHit(const Input& in, std::vector<Event>& out) {
    if (in.poison) {
        Event e = make(in, Kind::Poison, in.caster, in.target);
        e.amount = in.amount;
        out.push_back(std::move(e));
        return;
    }
    Event bolt = make(in, Kind::Cast, in.caster, in.target);
    bolt.boltAtHit = true;
    out.push_back(std::move(bolt));
    if (in.aimed >= 0 && in.amount > 0) {
        // A hit taken by a Guard Ally guard (the target): the block burst and shake on the guard, no word, then the
        // hit's number and words there with no hit burst or shake, and the K.O. if the guard fell.
        Event ward = make(in, Kind::Block, in.caster, in.target);
        ward.noWord = true;
        out.push_back(std::move(ward));
        Event e = make(in, Kind::Hit, in.caster, in.target);
        e.amount = in.amount;
        e.weakness = in.weakness;
        e.reflectedWord = in.reflected != 0;
        e.popOnly = true;
        out.push_back(std::move(e));
        if (in.knockedOut) out.push_back(make(in, Kind::KnockOut, in.caster, in.target));
        return;
    }
    if (in.blocked || in.aimed >= 0) {
        out.push_back(make(in, Kind::Block, in.caster, in.target));
        if (in.knockedOut) out.push_back(make(in, Kind::KnockOut, in.caster, in.target));
        return;
    }
    Event e = make(in, Kind::Hit, in.caster, in.target);
    e.amount = in.amount;
    e.weakness = in.weakness;
    e.reflectedWord = in.reflected != 0;
    out.push_back(std::move(e));
    if (in.knockedOut) out.push_back(make(in, Kind::KnockOut, in.caster, in.target));
}

void tourneyAssist(const Input& in, std::vector<Event>& out) {
    // A partner card does one of these; revive also reports the HP it gave back, which its name says.
    if (in.revived) {
        Event e = make(in, Kind::Heal, in.caster, in.target);
        e.amount = in.healed;
        e.label = upper(in.label);
        out.push_back(std::move(e));
    } else if (in.shielded || in.guarded) {
        Event e = make(in, Kind::Shield, in.caster, in.target);
        e.label = upper(in.label);
        out.push_back(std::move(e));
    } else if (in.healed > 0) {
        Event e = make(in, Kind::Heal, in.caster, in.target);
        e.amount = in.healed;
        e.label = plusAmount(in.healed);
        out.push_back(std::move(e));
    }
    if (in.power > 0) {
        Event e = make(in, Kind::PowerGift, in.caster, in.target);
        e.amount = in.power;
        e.label = upper(in.label);
        out.push_back(std::move(e));
    }
}
} // namespace

std::vector<Event> map(const Input& in) {
    std::vector<Event> out;
    switch (in.source) {
    case Source::ArenaCast:
        out.push_back(make(in, Kind::Cast, in.caster, in.target));
        break;
    case Source::ArenaHit:
        arenaHit(in, out);
        break;
    case Source::SelfCast:
        switch (in.selfEffect) {
        case SelfEffect::Cast:
            selfCast(in, out);
            break;
        case SelfEffect::Heal: {
            // Today's replay controller labels a self heal "+N" (CocosReplayController.kt:303).
            Event e = make(in, Kind::Heal, in.caster, in.caster);
            e.amount = in.amount;
            e.label = plusAmount(in.amount);
            out.push_back(std::move(e));
            break;
        }
        case SelfEffect::Shield: {
            Event e = make(in, Kind::Shield, in.caster, in.caster);
            e.label = upper(in.label);
            out.push_back(std::move(e));
            break;
        }
        }
        break;
    case Source::NoPower:
        out.push_back(make(in, Kind::NoPower, in.caster, in.caster));
        break;
    case Source::TourneyHit:
        tourneyHit(in, out);
        break;
    case Source::TourneyAssist:
        tourneyAssist(in, out);
        break;
    case Source::KnockOut:
        out.push_back(make(in, Kind::KnockOut, in.caster, in.target));
        break;
    }
    return out;
}
bool kindFrom(std::string_view name, Kind& out) {
    if (name == "CAST") out = Kind::Cast;
    else if (name == "HIT") out = Kind::Hit;
    else if (name == "HEAL") out = Kind::Heal;
    else if (name == "SHIELD") out = Kind::Shield;
    else if (name == "BLOCK") out = Kind::Block;
    else if (name == "KO") out = Kind::KnockOut;
    else if (name == "FAIL") out = Kind::NoPower;
    else return false;
    return true;
}

bool sourceFrom(std::string_view name, Source& out) {
    if (name == "ARENA_CAST") out = Source::ArenaCast;
    else if (name == "ARENA_HIT") out = Source::ArenaHit;
    else if (name == "SELF_CAST") out = Source::SelfCast;
    else if (name == "NO_POWER") out = Source::NoPower;
    else if (name == "TOURNEY_HIT") out = Source::TourneyHit;
    else if (name == "TOURNEY_ASSIST") out = Source::TourneyAssist;
    else if (name == "KNOCK_OUT") out = Source::KnockOut;
    else return false;
    return true;
}

bool selfEffectFrom(std::string_view name, SelfEffect& out) {
    if (name == "CAST") out = SelfEffect::Cast;
    else if (name == "HEAL") out = SelfEffect::Heal;
    else if (name == "SHIELD") out = SelfEffect::Shield;
    else return false;
    return true;
}

} // namespace rrfx
