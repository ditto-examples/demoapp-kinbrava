using Runeraid.V1;

namespace RuneRaid;

// One reliable control stream, one fighter and one bracket match.
internal sealed class FighterHandshake(string matchId, Envelope hello)
{
    const int RetryMs = 2000;
    uint? slot;
    bool readyAcknowledged;
    bool pastCalled;
    bool freshWelcome;
    long nextSend = Environment.TickCount64 + RetryMs;

    public void Receive(Envelope packet)
    {
        if (packet.TourneyWelcome is { } welcome)
        {
            freshWelcome = welcome.Role == TourneyRole.Fighter && welcome.MatchId == matchId;
            slot = freshWelcome ? welcome.Slot : null;
            readyAcknowledged = false;
            if (freshWelcome) nextSend = 0;
        }

        if (packet.TourneyMatch is not { } match || match.MatchId != matchId) return;
        if (match.Phase == TourneyPhase.Called)
        {
            // A restart can reuse this match ID. A new welcome followed by CALLED
            // identifies the next attempt; an old CALLED alone cannot reopen it.
            if (pastCalled && !freshWelcome) return;
            pastCalled = false;
            freshWelcome = false;
            if (match.Seats.Any(s => s.Slot == slot && s.PlayerId == hello.TourneyHello.PlayerId && s.Ready))
                readyAcknowledged = true;
        }
        else if (match.Phase is TourneyPhase.Countdown or TourneyPhase.Live or TourneyPhase.Finished or TourneyPhase.Replay)
        {
            pastCalled = true;
            freshWelcome = false;
        }
    }

    public Envelope? Due(long now)
    {
        if (pastCalled || readyAcknowledged || now < nextSend) return null;
        nextSend = now + RetryMs;
        return slot.HasValue ? new Envelope { TourneyReady = new() { MatchId = matchId } } : hello.Clone();
    }
}
