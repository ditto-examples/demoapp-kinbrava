using Runeraid.V1;

namespace RuneRaid;

internal static class PeerArenaCheck
{
    internal static void Run()
    {
        if (ClaimCodes.Hash("rr–7kq4 2m9x pa7") != "043bbb05e5b249499cfb0c28e0a9e35ce0b34daec8756630f10159ffa7f5409c")
            throw new InvalidDataException("Prize digest disagrees with the mobile fixture");
        var award = ClaimCodes.Generate();
        if (ClaimCodes.Hash((string)award["code"]!) != (string)award["hash"]!)
            throw new InvalidDataException("Generated prize cannot be redeemed");
        long start = ArenaNumbers.Current.CountdownMs;
        long end = start + ArenaNumbers.Current.MatchMs;
        using (var rules = Begin(start))
        {
            Step(rules, end);
            if (Step(rules, end + 9999).Any(e => e.TourneyMatch != null)) throw new InvalidDataException("Early unconfirmed result");
            var provisional = Step(rules, end + 10000).Single(e => e.TourneyMatch != null);
            if (provisional.TourneyMatch.Outcome != null) throw new InvalidDataException("An unanswered end awarded a result");
            var reply = new Envelope { ArenaKo = new() { Standing = true, HpPerMille = 900 } };
            var result = Step(rules, end + 10010, reply).Single(e => e.TourneyMatch != null);
            if (result.TourneyMatch.Outcome.WinnerSlot != 0 || Step(rules, end + 10020, reply).Any(e => e.TourneyMatch != null))
                throw new InvalidDataException("Late opponent end did not resolve exactly once");
        }
        foreach (bool win in new[] { true, false })
        {
            using var rules = Begin(start);
            long now = start + 10000;
            var remote = Step(rules, now, new Envelope() { ArenaState = new() { Hp = 120, MaxHp = 300, Glow = Element.Ice } })
                .Last(e => e.TourneyState != null).TourneyState;
            if (remote.Heroes[1].Weakness != "ice" || !remote.Heroes[1].Glowing)
                throw new InvalidDataException("Remote weakness hidden");
            var card = remote.Hand[0];
            var shot = Step(rules, now, new Envelope() { TourneyCast = new() { CastId = 1, CardId = card, TargetSlot = 1 } });
            if (!shot.Any(e => e.ArenaCast?.CastId == 1)) throw new InvalidDataException("Opening cast failed");
            uint seq = 0;
            do
            {
                if (++seq > 100) throw new InvalidDataException("Hero never knocked out");
                now += 100;
                shot = Step(rules, now, new Envelope() { ArenaCast = new() { CastId = seq, CardId = card, Multiplier = 1, AtMs = (uint)(now - start), LogSeq = seq } });
            } while (!shot.Any(e => e.ArenaKo != null));
            var final = Step(rules, now + 5,
                new() { ArenaHit = new() { CastId = 1, HpChange = -22, KnockedOut = true } },
                new() { ArenaKo = new() { Hlc = new() { Ms = (ulong)(now + (win ? -1 : 1)) }, LogSeq = seq + 1 } });
            var outcome = final.Single(e => e.TourneyMatch != null).TourneyMatch.Outcome;
            var state = final.Last(e => e.TourneyState != null).TourneyState;
            if (outcome.WinnerSlot != (win ? 0 : 1) || outcome.DamageDealt[0] != (win ? 22 : 0) ||
                (state.Heroes[0].Hp > 0) != win || state.Heroes[0].KnockedOut == win)
                throw new InvalidDataException("Double knockout disagreed with the order of the two deaths");
        }
        CheckBooth(["mage", "rogue"]);
        CheckBooth(["mage", "cleric", "warrior", "rogue"]);
        Console.WriteLine("Native 1v1 and 2v2 booth finals finished with private hands and damage credit");
        Console.WriteLine("Native Arena peer countdown, private hand, hits, late result and both double knockouts passed");
    }
    static void CheckBooth(string[] classes)
    {
        uint bots = (1u << classes.Length) - 1;
        using var room = new NativeArenaRoom(classes, bots, "CHECK");
        using var player = new NativeArenaBot(ArenaNumbers.Current);
        bool choseCard = false;
        var packets = new List<Envelope>();
        for (long now = 0; now <= ArenaNumbers.ForRoom(classes.Length).RoomConfig.Duration + 250; now += 250)
        {
            packets.Clear();
            room.Update(now, [], packets.Add);
            var states = packets.Where(p => p.TourneyState != null).OrderBy(p => p.Slot).ToArray();
            if (states.Length != classes.Length || states.Where((p, i) =>
                    p.Slot != i || p.TourneyState.Hand.Count == 0 || p.TourneyState.Heroes.Count != classes.Length).Any())
                throw new InvalidDataException("Booth failed to deliver every seat its own state");
            choseCard |= player.Choose(states[0].TourneyState, 0) is { Target: >= 0 };
            var result = packets.SingleOrDefault(p => p.TourneyMatch?.Phase == TourneyPhase.Finished);
            if (result == null) continue;
            var outcome = result.TourneyMatch.Outcome;
            if (!choseCard || outcome.DamageDealt.Count != classes.Length || outcome.HpPerMille.Count != classes.Length ||
                outcome.DamageDealt.All(damage => damage == 0))
                throw new InvalidDataException("Booth finished without combat results");
            return;
        }
        throw new InvalidDataException("Booth missed the match deadline");
    }

    static PeerArenaRules Begin(long start)
    {
        var rules = new PeerArenaRules("TEST", "mage", "cleric", true);
        Step(rules, 0, new Envelope() { ArenaHello = new() { MatchId = "TEST", ProtocolVersion = 13 } });
        Step(rules, start);
        return rules;
    }
    static List<Envelope> Step(PeerArenaRules rules, long now, params Envelope[] packets)
    {
        foreach (var p in packets) rules.Send(p);
        rules.Poll(now);
        var output = new List<Envelope>();
        while (rules.Messages.TryDequeue(out var e)) output.Add(e);
        return output;
    }
}
