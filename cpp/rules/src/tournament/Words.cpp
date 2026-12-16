#include "../Text.hpp"
#include "Tournament.hpp"

namespace rr::tournament {
const J &words(bool host_text) {
    static const J phone = J::parse(R"words({
  "heading": "TOURNAMENTS",
  "empty": "No tournament open right now. Ask at the booth.",
  "registerTitle": "REGISTER",
  "withdrawTitle": "WITHDRAW",
  "noHero": "Pick or make a hero first.",
  "writeFailed": "Could not save your entry. Try again.",
  "createTeamTitle": "CREATE A TEAM",
  "joinTeamTitle": "JOIN A TEAM",
  "playSoloTitle": "PLAY SOLO",
  "leaveTeamTitle": "LEAVE TEAM",
  "codeLabel": "TEAM CODE",
  "codeAccessibility": "Team code",
  "giveCode": "Give this code to your partner",
  "ladder": "LADDER",
  "yourPath": "YOUR PATH",
  "allMatches": "ALL MATCHES",
  "upNext": "Up next",
  "against": "against",
  "won": "won",
  "youreUp": "YOU'RE UP",
  "upCalled": "Your match against {name} is next. Stay close to the booth.",
  "upLive": "Your match against {name} is on.",
  "connecting": "Connecting to the host…",
  "readyWait": "Ready. The host starts the match.",
  "startingIn": "Starting in {n}",
  "youWon": "You won!",
  "youLost": "You lost.",
  "replayed": "A tie. The match will be replayed.",
  "nowPlaying": "Now playing: {a} against {b}",
  "watch": "WATCH",
  "stopWatching": "STOP WATCHING",
  "watchFull": "Watching is full. We'll keep trying.",
  "watchWaiting": "No match is on. The next one starts soon.",
  "watchingRow": "Watching: {a} against {b}",
  "watchWins": "{name} wins!",
  "aCard": "a card",
  "stopWatchingLabel": "Stop watching",
  "youWonForfeit": "You win: {name} forfeited.",
  "youLostForfeit": "This match went to {name} by forfeit.",
  "beatByForfeit": "{a} beat {b} by forfeit",
  "resultChanged": "The booth changed your last result: {a} beat {b}.",
  "resultReplay": "The booth will replay your last match.",
  "teamWins": "{team} win"
})words");
    static const J host = J::parse(R"words({
  "modeRaid": "RAID",
  "modeTournament": "PVP TOURNAMENT",
  "format": "FORMAT",
  "oneVOne": "1V1",
  "twoVTwo": "2V2",
  "open": "OPEN REGISTRATION",
  "opening": "Opening the registration…",
  "entrants": "ENTRANTS",
  "bot": "BOT",
  "remove": "REMOVE",
  "removeMessage": "This entry can't come back into this tournament. This can't be undone.",
  "removeConfirm": "Remove",
  "removeKeep": "Keep",
  "cancel": "CANCEL TOURNAMENT",
  "cancelTitle": "Cancel this tournament?",
  "cancelMessage": "Every phone sees it was cancelled. Entries are kept for 24 hours, then removed.",
  "cancelConfirm": "Cancel tournament",
  "cancelKeep": "Keep it open",
  "cancelling": "Cancelling the tournament…",
  "cancelFailed": "Could not cancel the tournament. Press CANCEL TOURNAMENT again.",
  "idleTitle": "PVP TOURNAMENT",
  "idleLine": "Pick 1V1 or 2V2, then OPEN REGISTRATION",
  "raidPaused": "Raid is paused during the tournament",
  "openFailed": "Could not open the registration. Press OPEN REGISTRATION again.",
  "openNoSync": "Waiting for sync to start. Relaunch the host if this stays.",
  "raidStarting": "Raid opens once the last registration is closed",
  "start": "START TOURNAMENT",
  "startTitle": "Start the tournament?",
  "startMessage": "Registration closes and the bracket is drawn. Nobody can join, leave or change hero after this.",
  "startConfirm": "Start",
  "startKeep": "Not yet",
  "starting": "Starting the tournament…",
  "startFailed": "Could not start the tournament. Press START TOURNAMENT again.",
  "startLocked": "Fill the bracket to start",
  "notFullAnyMore": "The bracket is no longer full.",
  "ladder": "LADDER",
  "champion": "CHAMPION",
  "championTbd": "To be decided",
  "cancelRunningMessage": "Every phone sees it was cancelled. The bracket is kept for 24 hours, then removed.",
  "newTournament": "NEW TOURNAMENT",
  "now": "NOW: {a} against {b}",
  "seatReady": "{name} · ready",
  "seatWaiting": "{name} · not here yet",
  "seatBot": "{name} · bot",
  "nextMatch": "NEXT MATCH",
  "startMatch": "START MATCH",
  "startingIn": "Starting in {n}",
  "liveLine": "{a} {pa}% · {b} {pb}% · {m}:{ss} left",
  "wins": "{name} wins",
  "replayLine": "A tie. The match will be replayed.",
  "boothWins": "{name} wins!",
  "seatNoShow": "{name}: not here yet · {m}:{ss}",
  "seatWaited": "{name}: not here yet · {m}:{ss} waited",
  "seatLost": "{name}: connection lost",
  "forfeitButton": "FORFEIT {name}",
  "forfeitTitle": "{name} forfeits?",
  "forfeitMessage": "{other} goes through to the next round.",
  "forfeitFinalMessage": "{other} wins the tournament.",
  "forfeitConfirm": "FORFEIT",
  "forfeitKeep": "KEEP WAITING",
  "restart": "RESTART MATCH",
  "restartTitle": "Restart this match?",
  "restartMessage": "Both heroes start again at full health.",
  "restartConfirm": "RESTART",
  "restartKeep": "KEEP PLAYING",
  "restartedLine": "This match starts again from the beginning.",
  "saving": "Saving the result…",
  "stillSaving": "Still saving. Keep the iPad on; the result is kept.",
  "winsByForfeit": "{name} wins by forfeit",
  "changeResult": "CHANGE RESULT",
  "changeTitle": "Change {a} against {b}",
  "changeWins": "{name} WINS",
  "changeAgain": "PLAY AGAIN",
  "changeConfirmTitle": "Change the result?",
  "changeConfirmWins": "{name} goes through instead.",
  "changeConfirmAgain": "The match is played again.",
  "changeConfirm": "CHANGE",
  "changeKeep": "KEEP RESULT",
  "changeConfirmFinalWins": "{name} wins the tournament instead.",
  "resumeTitle": "A TOURNAMENT IS RUNNING",
  "resumeLine": "{format} · {n} players · round {r} of {rounds}",
  "resumeNext": "Next: {a} against {b}",
  "resumeInterrupted": "{a} against {b} was playing and will start again.",
  "resume": "RESUME",
  "resuming": "Resuming…",
  "forfeitTeamButton": "FORFEIT {team}",
  "forfeitTeamTitle": "{team} forfeit?",
  "forfeitTeamMessage": "{other} go through to the next round.",
  "forfeitTeamFinalMessage": "{other} win the tournament.",
  "teamWins": "{team} win",
  "teamWinsByForfeit": "{team} win by forfeit",
  "changeTeamWins": "{team} WIN",
  "changeConfirmTeamWins": "{team} go through instead.",
  "changeConfirmTeamFinalWins": "{team} win the tournament instead.",
  "pingNotLinked": "not linked",
  "pingBluetooth": "Bluetooth only: no ping",
  "pingBusy": "no ping (busy)",
  "pingBot": "BOT",
  "pingLegend": "Ping, round trip to this iPad, last 60 s",
  "watchingStrip": "WATCHING ({n} of {cap})",
  "waitingForPartner": "WAITING FOR A PARTNER",
  "championsTitle": "CHAMPIONS",
  "championsLine": "{team} beat {other} in the final",
  "matchTitle": "MATCH {n}",
  "bracketWin": "WIN",
  "championTitle": "CHAMPION"
})words");
    return host_text ? host : phone;
}
} // namespace rr::tournament

namespace rr::tournament {
namespace {
const J &watch_words() {
    static const J text = {
        {"hit", "{caster} hits {target} with {card}: {n}"}, {"weak", "{line} Weak spot!"},
        {"blocked", "{target} blocks {caster}'s {card}"}, {"reflected", "{target} reflects {caster}'s {card}"},
        {"poison", "Poison hurts {target}: {n}"}, {"self", "{caster} casts {card}"},
        {"knockout", "{target} is knocked out!"}, {"winsByForfeit", words(true).at("winsByForfeit")},
        {"heals", "{caster} heals {target}"}, {"shields", "{caster} shields {target}"},
        {"guards", "{caster} guards {target}"}, {"givesPower", "{caster} gives {target} power"},
        {"revives", "{caster} revives {target}"}, {"teamWins", words(true).at("teamWins")},
        {"teamWinsByForfeit", words(true).at("teamWinsByForfeit")},
        {"guardedHit", "{target} takes {caster}'s {card} for {aimed}: {n}"}
    };
    return text;
}
const J &duel_words() {
    static const J text = {{"castOn", "Cast {card} on {name}"}, {"guarded", "GUARDED"}, {"knockedOut", "KNOCKED OUT"}};
    return text;
}
J launch_line(const string &state) {
    if (state == "READY") return nullptr;
    if (state == "WAITING_FOR_DOCUMENTS" || state == "CANCELLING_SAVED") return "Finishing the last registration…";
    if (state == "HELD_RAID_TABLE_IN_USE") return "Waiting for the Raid table to empty to resume the open registration.";
    if (state == "HELD_CANCEL_FAILED" || state == "HELD_NO_SYNC")
        return "Could not close the last registration yet. Trying again; relaunch the host if this stays.";
    throw std::invalid_argument("Unknown host launch state");
}
string hit_line(const J &q, bool assist) {
    const auto text = get(q, "text", watch_words());
    const auto &h = q.at("hit");
    const char *key = "hit";
    if (assist) {
        if (yes(h,"revived")) key = "revives";
        else if (yes(h,"guarded")) key = "guards";
        else if (yes(h,"shielded")) key = "shields";
        else if (num(h,"power") > 0) key = "givesPower";
        else if (num(h,"healed") > 0) key = "heals";
        else key = "self";
    } else if (yes(h,"knockedOut")) key = "knockout";
    else if (yes(h,"selfCast")) key = "self";
    else if (yes(h,"poison")) key = "poison";
    else if (yes(h,"blocked")) key = "blocked";
    else if (yes(h,"reflected")) key = "reflected";
    else if (!get(h,"aimed").is_null() && !get(q,"aimedName").is_null()) key = "guardedHit";
    string line = substitute(str(text,key), "{caster}", str(q,"casterName"));
    line = substitute(line,"{target}",str(q,"targetName"));
    line = substitute(line,"{card}",str(q,"cardName"));
    if (assist) return line;
    line = substitute(line,"{n}",std::to_string(num(h,"damage")));
    line = substitute(line,"{aimed}",str(q,"aimedName"));
    if (yes(h,"weakness") && (string(key) == "hit" || string(key) == "guardedHit"))
        return substitute(str(text,"weak"),"{line}",line);
    return line;
}
}
J screen_rule(const J &q) {
    const string op = str(q,"op");
    if (op == "watchWords") return watch_words();
    if (op == "teamDuelWords") return duel_words();
    if (op == "hitLine" || op == "assistLine") return hit_line(q,op == "assistLine");
    if (op == "castOn") {
        auto line = substitute(str(get(q,"text",duel_words()),"castOn"), "{card}", str(q,"cardName"));
        return substitute(line,"{name}",str(q,"heroName"));
    }
    if (op == "resultLine" || op == "teamResultLine") {
        if (get(q,"name").is_null() || str(q,"how") == "REPLAY") return nullptr;
        const bool team = op == "teamResultLine", forfeited = str(q,"how") == "FORFEIT";
        auto text = get(q,"text",watch_words());
        string line = team ? str(text, forfeited ? "teamWinsByForfeit" : "teamWins")
                           : (forfeited ? str(text,"winsByForfeit") : str(q,"wins"));
        return substitute(line,team ? "{team}" : "{name}",str(q,"name"));
    }
    if (op == "hostLaunchLine") return launch_line(str(q,"launch"));
    static constexpr auto raid_in_use = "Finish or leave the raid first";
    if (op == "openLockLine") {
        if (yes(q,"raidTableInUse")) return raid_in_use;
        return yes(q,"syncRunning") ? J(nullptr) : words(true).at("openNoSync");
    }
    if (op == "modeLockLine") {
        auto line = launch_line(str(q,"launch"));
        if (!line.is_null()) return line;
        if (yes(q,"tournamentRunning")) return "Cancel the tournament first";
        if (yes(q,"registrationOpen")) return "Cancel the registration first";
        if (yes(q,"inRaid") && yes(q,"raidTableInUse")) return raid_in_use;
        return nullptr;
    }
    if (op == "removeTitle") {
        auto name = rr_text::trim(str(q,"name"));
        return "Remove " + (name.empty() ? "this player" : name) + " from the tournament?";
    }
    if (op == "watchingStripLine") {
        auto line = substitute(str(words(true),"watchingStrip"),"{n}",std::to_string(num(q,"n")));
        return substitute(line,"{cap}",std::to_string(num(q,"cap")));
    }
    if (op == "typedCode") {
        string code;
        for (char c : str(q,"code")) {
            if (c >= 'a' && c <= 'z') c += 'A' - 'a';
            if (c >= 'A' && c <= 'Z') code += c;
            if (code.size() == 4) break;
        }
        return code;
    }
    if (op == "withHero") {
        auto s = q.at("status");
        if (!yes(q,"hasHero") && str(s,"state") == "NOT_REGISTERED") {
            s["line"] = words(false).at("noHero");
            for (auto flag : {"canRegister","canPickTeam","canPlaySolo","canCreateTeam"}) s[flag] = false;
        }
        return s;
    }
    if (op == "teamName") return join(q.at("names").get<vector<string>>()," & ");
    if (op == "role" || op == "canWatch") {
        const auto &b = q.at("b");
        auto player = str(q,"player");
        auto m = current(b.at("matches"));
        J seat = nullptr;
        if (!m.is_null()) seat = by(seats(b,str(m,"id")),"playerId",player);
        if (op == "canWatch") {
            const auto entrant = get(b.at("entrants"),player);
            return !entrant.is_null() && !yes(entrant,"bot") && seat.is_null();
        }
        if (seat.is_null()) return nullptr;
        return {{"matchId",str(m,"id")},{"slot",num(seat,"slot")}};
    }
    if (op == "canStart") {
        const auto &v = q.at("view"), &t = v.at("tournament");
        return is(t,"REGISTRATION") && yes(fill(int(v.at("accepted").size()),two(t)),"full");
    }
    if (op == "matchNumber") {
        const auto id = str(q,"match");
        const auto middle = id.find('m');
        if (id.size() < 4 || id[0] != 'r' || id[1] < '1' || id[1] > '9' || middle == string::npos ||
            middle + 1 == id.size() || id.find_first_not_of("0123456789",1) != middle ||
            id.find_first_not_of("0123456789",middle+1) != string::npos ||
            (id[middle+1] == '0' && middle+2 != id.size())) return nullptr;
        try {
            int index = std::stoi(id.substr(middle+1));
            return index == INT32_MAX ? INT32_MIN : index+1;
        } catch (const std::out_of_range &) { return nullptr; }
    }
    throw std::invalid_argument("Unknown tournament operation");
}
} // namespace rr::tournament
