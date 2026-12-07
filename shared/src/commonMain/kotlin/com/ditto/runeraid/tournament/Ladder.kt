package com.ditto.runeraid.tournament

import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.SeededRng

/**
 * The frozen bracket START writes: who plays (by player id), the teams (1v1: one per player), the matches, the champion
 * once known. [format] and [seed] are the tournament's ([Match] plays both formats, phase 7, and derives each match's stage
 * from the seed).
 */
data class TourneyBracket(
    val entrants: Map<String, FrozenEntrant>, val teams: Map<String, FrozenTeam>,
    val matches: List<BracketMatch>, val champion: String?,
    val format: TourneyFormat, val seed: Long,
)

enum class Side { A, B }

/** One match on a ladder. [a] / [b] are team names or "Winner of x / y" / "To be decided"; [next] is the match to play now; [mine] is on my path. */
data class LadderMatch(
    val id: String, val a: String, val b: String, val winner: Side?, val next: Boolean, val mine: Boolean,
    /** The match is live (its fight is on). */
    val live: Boolean = false,
    /** "UP" while the match is called, "LIVE" while it is live, else null ([next] is then the match after it). */
    val tag: String? = null,
    /**
     * The done match's line (phase 6, Decision 7): "{a} beat {b} by forfeit" ([PhoneText.beatByForfeit], winner first)
     * when it ended by [MatchEnd.FORFEIT]; null otherwise (the winner mark says who won).
     */
    val line: String? = null,
    /**
     * The player ids of side A's / side B's members (one in 1v1, two in 2v2), in team order; empty while that side is
     * still undecided. The booth looks each side's portraits up by them (plan 2026-12-04 Task 7).
     */
    val sideA: List<String> = emptyList(),
    val sideB: List<String> = emptyList(),
)

/** One round's matches. [title] is "ROUND n", the last round "FINAL". */
data class LadderRound(val title: String, val matches: List<LadderMatch>)

/** What the host's ladder shows. [championName] is null until the final is played (screens show `championTbd`). */
data class HostLadder(val title: String, val nextLine: String?, val championName: String?, val rounds: List<LadderRound>)

enum class LadderState { IN, OUT, CHAMPION, NOT_IN, OVER }

/**
 * What a phone's ladder shows; [path] is my matches (played and still to come) in play order. [up]: my match is called
 * or live (YOU'RE UP). [nowLine]: "Now playing: Vex against Mara" while someone else's match is live.
 */
data class PhoneLadder(
    val state: LadderState, val line: String, val partnerLine: String?, val nextLine: String?,
    val championLine: String?, val path: List<LadderMatch>, val rounds: List<LadderRound>,
    val up: PhoneUp?, val nowLine: String?,
    /** WATCH shows (phase 5, Decision 2): a match is called or live, mine is not, and [Match.canWatch]. */
    val canWatch: Boolean = false,
) {
    companion object {
        /**
         * The line a phone shows on its ladder when the booth changed its own last result (phase 6, Decision 7), from the
         * bracket it saw [before] and the one it sees [now]: my last match is the latest `done` match of mine in [before].
         * - it is `done` in [now] with another winner: "The booth changed your last result: {a} beat {b}." (the new
         *   winner first);
         * - it is no longer `done` (PLAY AGAIN): "The booth will replay your last match.";
         * - otherwise, with no [before], or when [playerId] is in no team: null. A match that just finished is not a
         *   change (it was not `done` before).
         */
        fun correctionLine(before: TourneyBracket?, now: TourneyBracket, playerId: String, text: PhoneText): String? {
            val b = before ?: return null
            val mine = now.teams.values.firstOrNull { playerId in it.members }?.id ?: return null
            val last = b.matches.filter { it.status == MatchStatus.DONE && (it.teamA == mine || it.teamB == mine) }
                .maxWithOrNull(compareBy({ it.round }, { it.index })) ?: return null
            val m = now.matches.firstOrNull { it.id == last.id } ?: return null
            if (m.status != MatchStatus.DONE) return text.resultReplay
            val winner = m.winner ?: return null
            if (winner == last.winner) return null
            val loser = (if (winner == m.teamA) m.teamB else m.teamA) ?: return null
            val a = now.teams[winner]?.name ?: return null
            val c = now.teams[loser]?.name ?: return null
            return text.resultChanged.replace("{a}", a).replace("{b}", c)
        }
    }
}

/** My match is called ([live] false: "…is next. Stay close to the booth.") or live ("…is on."). */
data class PhoneUp(val matchId: String, val live: Boolean, val line: String)

/**
 * The matches a test result changed (the played match and the one it fed) and the champion when the final was played.
 * [reopen] (phase 6, Decision 4): PLAY AGAIN on the final; the writer (Swift `Tourney.resultDocument`) writes
 * `champion: null` and `status: "running"` (shared vector `V_RESULT_REOPEN_WRITE`), and [champion] is then null.
 */
data class LadderChange(val matches: List<BracketMatch>, val champion: String?, val reopen: Boolean = false)

/**
 * What a relaunched host shows for a running tournament before RESUME (phase 6, Decision 6): [title] "A TOURNAMENT IS
 * RUNNING", [line] "1V1 · 8 players · round 2 of 3", [next] "Next: Vex against Mara" or "Vex against Mara was playing
 * and will start again." (null when no match can be named).
 */
data class ResumeCard(val title: String, val line: String, val next: String?)

/** Tournament ladder rules (START, the bracket read back, ladder lines). Later tasks add to this object. */
object Ladder {
    private val matchIdForm = Regex("^r([1-9][0-9]*)m(0|[1-9][0-9]*)$")

    /**
     * A match's 1-based place in its round, from its id ("r1m0" → 1, "r2m1" → 2), for the booth's "MATCH {n}"
     * ([HostText.matchTitle]); null for an id not in that form.
     */
    fun matchNumber(matchId: String): Int? =
        matchIdForm.matchEntire(matchId)?.groupValues?.get(2)?.toIntOrNull()?.plus(1)

    /** A booth estimate (walk on, pick, change over), not a game number, so it is not in balance.json. */
    const val CHANGEOVER_MS = 40_000L

    /** START is offered only while registration is open and the counted entrants are exactly a bracket size. */
    fun canStart(v: RegistrationView): Boolean =
        v.tournament.status == TourneyStatus.REGISTRATION && Bracket.fill(v.accepted.size, v.tournament.format).full

    /** "16 players · 15 matches · about 55 minutes"; null unless [players] is a bracket size of [format]. */
    fun estimate(players: Int, format: TourneyFormat, balance: Balance): String? {
        if (players !in Bracket.sizes(format)) return null
        val teams = players / format.teamSize
        val matches = Bracket.matchCount(teams)
        val perMatchMs = balance.arena.matchMs + balance.arena.countdownMs + CHANGEOVER_MS
        val minutes = maxOf(5L, (matches * perMatchMs + 150_000L) / 300_000L * 5L)
        val parts = listOfNotNull(
            "$players players",
            if (format == TourneyFormat.TWO_V_TWO) "$teams teams" else null,
            "$matches ${if (matches == 1) "match" else "matches"}",
            "about $minutes minutes",
        )
        return parts.joinToString(" · ")
    }

    /**
     * Freezes the counted entrants into a bracket, or null unless [canStart] (the count may have changed since START
     * was shown). The waiting list is never frozen. 2v2 keeps the prebuilt teams and pairs [RegistrationView.toPair]
     * (fewest same-class teams); the draw is by [seedFor]. Never throws.
     */
    fun freeze(v: RegistrationView, balance: Balance): TourneyBracket? {
        if (!canStart(v)) return null
        return try {
            val t = v.tournament
            val entrants = v.accepted.associate {
                it.playerId to FrozenEntrant(it.playerId, it.heroId, Registration.heroName(it, balance), it.heroClass,
                    it.portraitId, it.deviceCode, it.bot)
            }
            val byId = v.accepted.associateBy { it.playerId }
            // Members in the order the registration shows them: prebuilt creator first then place in line, drawn by place in line.
            fun named(id: String, members: List<String>, prebuilt: Boolean): FrozenTeam {
                val ordered = if (prebuilt) members.map { byId.getValue(it) }.sortedWith(compareBy(Teams.takeOrder) {
                    TourneyEntry(it.playerId, it.heroClass, it.teamCode, it.registeredAtMs, it.teamCreator)
                }) else members.map { byId.getValue(it) }.sortedWith(compareBy({ it.registeredAtMs }, { it.playerId }))
                return FrozenTeam(id, ordered.map { it.playerId }, TeamName.of(ordered.map { entrants.getValue(it.playerId).name }))
            }
            val teams: List<FrozenTeam> = if (t.format == TourneyFormat.ONE_V_ONE) {
                v.accepted.map { FrozenTeam(it.playerId, listOf(it.playerId), entrants.getValue(it.playerId).name) }
            } else {
                val pairs = Teams.pairSolos(v.toPair.map { TourneyEntry(it.playerId, it.heroClass) }, seedFor(t.seed, "pair"))
                v.teams.map { named(it.id, it.members, prebuilt = true) } + pairs.map { named(it.id, it.members, prebuilt = false) }
            }
            val matches = Bracket.draw(teams.map { it.id }, seedFor(t.seed, "draw"))
            TourneyBracket(entrants, teams.associateBy { it.id }, matches, null, t.format, t.seed)
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: NoSuchElementException) {
            null
        }
    }

    /**
     * The bracket read back from a running or finished document, or null unless it is whole: a power-of-two number of
     * teams (2..32) with `teams - 1` matches, every named team / winner a team, every team member an entrant, every
     * round-1 match with both teams, one final. Never throws; a phone shows "started" with no ladder for null.
     */
    fun bracketOf(t: TourneyDoc): TourneyBracket? {
        if (t.status != TourneyStatus.RUNNING && t.status != TourneyStatus.DONE) return null
        val n = t.teams.size
        if (n !in 2..Bracket.MAX_PLAYERS || (n and (n - 1)) != 0 || t.matches.size != n - 1) return null
        if (t.teams.values.any { it.members.isEmpty() || it.members.any { m -> m !in t.entrants } }) return null
        val ids = t.matches.map { it.id }.toSet()
        if (ids.size != t.matches.size) return null
        if (t.matches.count { it.feedsMatch == null } != 1 || t.matches.any { it.feedsMatch != null && it.feedsMatch !in ids }) return null
        if (t.matches.count { it.round == 1 } != n / 2) return null
        // Feeds go up exactly one round to match index / 2, so no cycle, no self-feed and at most two feeders per match.
        val byId = t.matches.associateBy { it.id }
        if (t.matches.any { m -> m.feedsMatch != null && byId.getValue(m.feedsMatch).let { it.round != m.round + 1 || it.index != m.index / 2 } }) return null
        if (t.teams.values.flatMap { it.members }.let { it.size != it.toSet().size }) return null     // a player in two teams
        val round1 = t.matches.filter { it.round == 1 }.flatMap { listOf(it.teamA, it.teamB) }
        if (round1.size != n || round1.toSet().size != n) return null                                  // each team in one round-1 slot
        for (m in t.matches) {
            if (listOfNotNull(m.teamA, m.teamB, m.winner).any { it !in t.teams }) return null
            if (m.round == 1 && (m.teamA == null || m.teamB == null)) return null
        }
        return TourneyBracket(t.entrants, t.teams, t.matches, t.champion, t.format, t.seed)
    }

    /** [text]: the phone words the bracket's lines use (final review M12: never the global ones behind the caller's back). */
    fun host(t: TourneyDoc, text: PhoneText = Registration.phoneText): HostLadder? {
        val b = bracketOf(t) ?: return null
        val done = t.status == TourneyStatus.DONE
        val championId = b.champion ?: Bracket.champion(b.matches)
        return HostLadder(
            title = "PVP TOURNAMENT · ${TourneyDocs.formatWire(t.format).uppercase()} · ${if (done) "OVER" else "STARTED"}",
            nextLine = if (done) null else nextOf(b)?.let { "NEXT: ${it.first} against ${it.second}" },
            championName = championId?.let { b.teams[it]?.name },
            rounds = rounds(b, nextMatch = if (done) null else upNext(b), mineTeam = null, text = text),
        )
    }

    /**
     * The champions screen's line, "{team} beat {other} in the final" ([HostText.championsLine]), the final's winner
     * first; null until the tournament is done. Teams are named as [host] names them (hero names in 1v1).
     */
    fun championsLine(t: TourneyDoc, text: HostText = Registration.hostText): String? {
        val b = bracketOf(t) ?: return null
        if (t.status != TourneyStatus.DONE) return null
        val final = b.matches.singleOrNull { it.feedsMatch == null } ?: return null
        val winner = final.winner ?: return null
        val loser = (if (winner == final.teamA) final.teamB else final.teamA) ?: return null
        val a = b.teams[winner]?.name ?: return null
        val o = b.teams[loser]?.name ?: return null
        return text.championsLine.replace("{team}", a).replace("{other}", o)
    }

    fun phone(t: TourneyDoc, myPlayerId: String, text: PhoneText = Registration.phoneText): PhoneLadder? {
        val b = bracketOf(t) ?: return null
        val done = t.status == TourneyStatus.DONE
        val championId = b.champion ?: Bracket.champion(b.matches)
        val championLine = championId?.let { c -> b.teams[c]?.let { "Champion: ${it.name}" } }
        val nextLine = if (done) null else nextOf(b)?.let { "Next: ${it.first} against ${it.second}" }
        val next = if (done) null else upNext(b)
        val mine = b.teams.values.firstOrNull { myPlayerId in it.members }
        val words = text
        val on = b.matches.filter { it.status == MatchStatus.CALLED || it.status == MatchStatus.LIVE }
        val myMatch = mine?.let { me -> on.firstOrNull { it.teamA == me.id || it.teamB == me.id } }
        val up = myMatch?.let { m ->
            val other = b.teams[if (m.teamA == mine.id) m.teamB else m.teamA]?.name
            other?.let { PhoneUp(m.id, m.status == MatchStatus.LIVE, (if (m.status == MatchStatus.LIVE) words.upLive else words.upCalled).replace("{name}", it)) }
        }
        val nowLine = on.firstOrNull { it.status == MatchStatus.LIVE && it.id != myMatch?.id }?.let { m ->
            val a = b.teams[m.teamA]?.name ?: return@let null
            val c = b.teams[m.teamB]?.name ?: return@let null
            words.nowPlaying.replace("{a}", a).replace("{b}", c)
        }
        val canWatch = on.isNotEmpty() && myMatch == null && Match.canWatch(b, myPlayerId)
        if (mine == null) {
            return PhoneLadder(
                if (done) LadderState.OVER else LadderState.NOT_IN,
                if (done) "This tournament is over." else "This tournament has started. Follow the ladder below.",
                null, nextLine, championLine, emptyList(), rounds(b, next, null, words), null, nowLine,
            )
        }
        val two = t.format == TourneyFormat.TWO_V_TWO
        val partner = if (two) mine.members.firstOrNull { it != myPlayerId }?.let { b.entrants[it]?.name } else null
        val partnerLine = partner?.let { "Your partner: $it" }
        val chain = chainOf(b, mine.id)
        val rounds = rounds(b, next, mine.id, words)
        val path = chain.map { m -> rounds.flatMap { it.matches }.first { it.id == m.id } }
        val lastRound = b.matches.maxOf { it.round }
        fun state(s: LadderState, line: String) = PhoneLadder(s, line, partnerLine, nextLine, championLine, path, rounds, up, nowLine, canWatch)
        if (championId == mine.id) return state(LadderState.CHAMPION, if (two) "Your team is the champion!" else "You're the champion!")
        val upcoming = b.matches.filter { it.status != MatchStatus.DONE && (it.teamA == mine.id || it.teamB == mine.id) }
            .minWithOrNull(compareBy({ it.round }, { it.index }))
        if (upcoming != null) {
            val from = Bracket.matchesBefore(b.matches, mine.id) ?: 0
            val away = when (from) { 0 -> "up next"; 1 -> "1 match from now"; else -> "$from matches from now" }
            val what = if (upcoming.round == lastRound) "the final" else "round ${upcoming.round}"
            return state(LadderState.IN, "Your next match: $what against ${opponentOf(b, upcoming, mine.id)}, $away")
        }
        val lost = b.matches.filter { it.status == MatchStatus.DONE && (it.teamA == mine.id || it.teamB == mine.id) && it.winner != mine.id }
            .maxByOrNull { it.round }
            ?: return PhoneLadder(LadderState.NOT_IN, "This tournament has started. Follow the ladder below.", null, nextLine, championLine, emptyList(), rounds(b, next, null, words), null, nowLine, canWatch)
        val where = if (lost.round == lastRound) "the final" else "round ${lost.round}"
        return state(LadderState.OUT, "${if (two) "Your team is" else "You're"} out in $where. Thanks for playing!")
    }

    /**
     * The host's entrant rows of a running or finished tournament, from the frozen bracket only (never the live entries:
     * a late REGISTER, a withdrawal or a hero change after START doesn't change them). In bracket order: round 1's
     * matches by index, side A's members then side B's. Frozen name, class, portrait and bot tag; in 2v2 the team line is
     * the drawn or prebuilt team ("Team: Vex & Mara"), in 1v1 "". Never over the limit (the waiting list isn't frozen).
     * Empty unless [bracketOf] reads a whole bracket. Never throws.
     */
    fun hostRows(t: TourneyDoc, balance: Balance): List<HostRow> {
        val b = bracketOf(t) ?: return emptyList()
        val two = t.format == TourneyFormat.TWO_V_TWO
        return b.matches.filter { it.round == 1 }.sortedBy { it.index }
            .flatMap { listOfNotNull(it.teamA, it.teamB) }
            .mapNotNull { b.teams[it] }
            .flatMap { team ->
                team.members.mapNotNull { id ->
                    val e = b.entrants[id] ?: return@mapNotNull null
                    HostRow(id, e.name, e.heroClass, e.portraitId, e.bot, if (two) "Team: ${team.name}" else "",
                        overLimit = false, className = Registration.className(e.heroClass, balance),
                        teamId = if (two) team.id else "", teamName = if (two) team.name else "")
                }
            }
    }

    /** "Started · round 1 of 3", "Started · the final", "Over · Champion: Vex"; "Started" / "Over" when no bracket can be read. */
    fun lobbyLine(t: TourneyDoc): String? {
        if (t.status != TourneyStatus.RUNNING && t.status != TourneyStatus.DONE) return null
        val b = bracketOf(t)
        if (t.status == TourneyStatus.DONE) {
            val c = b?.let { (it.champion ?: Bracket.champion(it.matches))?.let { id -> it.teams[id]?.name } }
            return if (c != null) "Over · Champion: $c" else "Over"
        }
        val next = b?.let { Bracket.next(it.matches) } ?: return "Started"
        return if (next.round == b.matches.maxOf { it.round }) "Started · the final"
        else "Started · round ${next.round} of ${b.matches.maxOf { it.round }}"
    }

    /**
     * Records up to [count] results (all when negative) in play order as [MatchEnd.TEST]: the team with a person beats a
     * team of bots (the reverse with [botsWin]); otherwise a seeded coin per match ([seedFor] "test:<id>"). Null when
     * nothing was recorded (no whole running bracket, nothing left to play, count 0).
     */
    fun testAdvance(t: TourneyDoc, count: Int, botsWin: Boolean): LadderChange? {
        if (t.status != TourneyStatus.RUNNING || count == 0) return null
        val b = bracketOf(t) ?: return null
        var matches = b.matches
        var played = 0
        while (count < 0 || played < count) {
            val m = Bracket.next(matches) ?: break
            val a = m.teamA ?: break
            val c = m.teamB ?: break
            fun person(team: String) = b.teams.getValue(team).members.any { b.entrants[it]?.bot == false }
            val winner = when {
                person(a) != person(c) -> if (person(a) != botsWin) a else c
                SeededRng(seedFor(t.seed, "test:${m.id}")).nextInt(2) == 0 -> a
                else -> c
            }
            val after = Bracket.advance(matches, m.id, winner, MatchEnd.TEST)
            if (after == matches) break
            matches = after; played++
        }
        if (played == 0) return null
        val before = b.matches.associateBy { it.id }
        val champion = if (b.champion == null) Bracket.champion(matches) else null
        return LadderChange(matches.filter { before[it.id] != it }, champion)
    }

    /**
     * The RESUME card (phase 6, Decision 6) of a running tournament; null once it has a champion (in the document or in
     * its matches). The round is the called or live match's, else [Bracket.next]'s, else the last round. [ResumeCard.next]
     * names the called match ("Next: …"), a live one as interrupted (a relaunch starts it again), else [Bracket.next].
     */
    fun resumeCard(t: TourneyBracket, text: HostText): ResumeCard? {
        if (t.champion != null || Bracket.champion(t.matches) != null || t.matches.isEmpty()) return null
        val rounds = t.matches.maxOf { it.round }
        val current = Match.current(t)
        val m = current ?: Bracket.next(t.matches)
        val format = if (t.format == TourneyFormat.ONE_V_ONE) text.oneVOne else text.twoVTwo
        val line = text.resumeLine.replace("{format}", format).replace("{n}", t.entrants.size.toString())
            .replace("{r}", (m?.round ?: rounds).toString()).replace("{rounds}", rounds.toString())
        val next = m?.let {
            val a = t.teams[it.teamA]?.name ?: return@let null
            val b = t.teams[it.teamB]?.name ?: return@let null
            (if (it.status == MatchStatus.LIVE) text.resumeInterrupted else text.resumeNext).replace("{a}", a).replace("{b}", b)
        }
        return ResumeCard(text.resumeTitle, line, next)
    }

    // ---- reading helpers ----

    /** The match to play after the one that is called or live (the next one when none is): never repeats "NOW". */
    private fun upNext(b: TourneyBracket): BracketMatch? =
        Bracket.next(b.matches.filter { it.status != MatchStatus.CALLED && it.status != MatchStatus.LIVE })

    private fun nextOf(b: TourneyBracket): Pair<String, String>? {
        val m = upNext(b) ?: return null
        return (b.teams[m.teamA]?.name ?: return null) to (b.teams[m.teamB]?.name ?: return null)
    }

    private fun feeders(b: TourneyBracket, m: BracketMatch): Pair<BracketMatch?, BracketMatch?> {
        val f = b.matches.filter { it.feedsMatch == m.id }
        return f.firstOrNull { it.index % 2 == 0 } to f.firstOrNull { it.index % 2 == 1 }
    }

    private fun feederText(b: TourneyBracket, feeder: BracketMatch?): String? {
        val x = b.teams[feeder?.teamA]?.name ?: return null
        val y = b.teams[feeder?.teamB]?.name ?: return null
        return "$x / $y"
    }

    private fun slotName(b: TourneyBracket, m: BracketMatch, side: Side): String {
        val id = if (side == Side.A) m.teamA else m.teamB
        b.teams[id]?.let { return it.name }
        val (fa, fb) = feeders(b, m)
        return feederText(b, if (side == Side.A) fa else fb)?.let { "Winner of $it" } ?: "To be decided"
    }

    private fun opponentOf(b: TourneyBracket, m: BracketMatch, mine: String): String {
        val side = if (m.teamA == mine) Side.B else Side.A
        val id = if (side == Side.A) m.teamA else m.teamB
        b.teams[id]?.let { return it.name }
        val (fa, fb) = feeders(b, m)
        return feederText(b, if (side == Side.A) fa else fb)?.let { "the winner of $it" } ?: "an opponent still to be decided"
    }

    /** The matches on a team's way: from its round-1 match up the feeds, ending after the match it lost. */
    private fun chainOf(b: TourneyBracket, teamId: String): List<BracketMatch> {
        val byId = b.matches.associateBy { it.id }
        var m: BracketMatch? = b.matches.firstOrNull { it.round == 1 && (it.teamA == teamId || it.teamB == teamId) }
        val out = ArrayList<BracketMatch>()
        while (m != null && out.size < b.matches.size) {
            out += m
            if (m.status == MatchStatus.DONE && m.winner != teamId) break
            m = m.feedsMatch?.let { byId[it] }
        }
        return out
    }

    /** "{a} beat {b} by forfeit" for a done match that ended by forfeit, the winner first; else null. */
    private fun forfeitLine(b: TourneyBracket, m: BracketMatch, text: PhoneText): String? {
        if (m.status != MatchStatus.DONE || m.how != MatchEnd.FORFEIT) return null
        val winner = m.winner ?: return null
        val loser = (if (winner == m.teamA) m.teamB else m.teamA) ?: return null
        val a = b.teams[winner]?.name ?: return null
        val c = b.teams[loser]?.name ?: return null
        return text.beatByForfeit.replace("{a}", a).replace("{b}", c)
    }

    private fun rounds(b: TourneyBracket, nextMatch: BracketMatch?, mineTeam: String?, text: PhoneText): List<LadderRound> {
        val mineIds = mineTeam?.let { chainOf(b, it).map { m -> m.id }.toSet() } ?: emptySet()
        val last = b.matches.maxOf { it.round }
        return b.matches.groupBy { it.round }.entries.sortedBy { it.key }.map { (round, ms) ->
            LadderRound(if (round == last) "FINAL" else "ROUND $round", ms.sortedBy { it.index }.map { m ->
                LadderMatch(
                    m.id, slotName(b, m, Side.A), slotName(b, m, Side.B),
                    winner = when (m.winner) { null -> null; m.teamA -> Side.A; m.teamB -> Side.B; else -> null },
                    next = m.id == nextMatch?.id, mine = m.id in mineIds,
                    live = m.status == MatchStatus.LIVE,
                    tag = when (m.status) { MatchStatus.CALLED -> "UP"; MatchStatus.LIVE -> "LIVE"; else -> null },
                    line = forfeitLine(b, m, text),
                    sideA = m.teamA?.let { b.teams[it]?.members }.orEmpty(),
                    sideB = m.teamB?.let { b.teams[it]?.members }.orEmpty(),
                )
            })
        }
    }

    /**
     * One seed per use, derived from the tournament seed: [use] is "pair", "draw", "test:<matchId>", "arena:<matchId>" ([Match.stageSeed]).
     * Result is in 1..2^62; FNV-1a over the UTF-8 bytes written out, so no platform hashCode.
     */
    fun seedFor(seed: Long, use: String): Long {
        val v = SeededRng(seed xor fnv1a64(use)).nextLong() ushr 2
        return if (v == 0L) 1L else v
    }

    private fun fnv1a64(s: String): Long {
        var h = -0x340d631b7bdddcdbL // 0xCBF29CE484222325
        for (b in s.encodeToByteArray()) {
            h = h xor (b.toLong() and 0xFF)
            h *= 0x100000001B3L
        }
        return h
    }
}
