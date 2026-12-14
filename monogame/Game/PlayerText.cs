using System.Globalization;
using Runeraid.V1;

namespace RuneRaid;

// Player-facing lines for protocol answers, worded as the Swift player's TableClient and TourneyMatchClient show them.
// Never put a protobuf enum name on screen.
internal static class PlayerText
{
    // 1,234 (NumberText.grouped).
    internal static string Grouped(long value) => value.ToString("N0", CultureInfo.InvariantCulture);

    // TableClient.swift, `.joinRefused`.
    internal static string JoinRefused(JoinRefusal reason) => reason switch
    {
        JoinRefusal.TableFull => "This table is full.",
        JoinRefusal.Tournament => "This table is running a PvP tournament. The Raid is paused until it ends.",
        JoinRefusal.Starting => "This table is starting up. Try again in a moment.",
        _ => "This raid has already started. Wait for the next one."
    };

    // TableClient.swift, `.castResult` when the outcome is not OK. `name`: the card or item, null when unknown.
    // `target`: the card's balance `target` ("ally" needs a teammate).
    internal static string CastRefused(CastOutcome outcome, string? name, string? target = null, bool interrupt = false)
    {
        if (interrupt)
            return outcome switch
            {
                CastOutcome.NoTarget => "Interrupt: nothing to stop",
                CastOutcome.KnockedDown => "You're knocked down",
                _ => "Interrupt already used this run"
            };
        string card = string.IsNullOrEmpty(name) ? "Cast" : name;
        return outcome switch
        {
            CastOutcome.NoPower => $"{card}: not enough power",
            CastOutcome.KnockedDown => "You're knocked down",
            CastOutcome.NoTarget => name == "Revive" ? $"{card}: nobody is knocked down"
                : target == "ally" ? $"{card}: pick a teammate" : $"{card}: no target",
            _ => $"{card}: can't play that now"
        };
    }

    // TourneyMatchClient.swift, `.refused`.
    internal static string TourneyCastRefused(TourneyCastStatus status, string? name)
    {
        string card = string.IsNullOrEmpty(name) ? "Cast" : name;
        return status == TourneyCastStatus.TourneyCastNoPower ? $"{card}: not enough power" : $"{card}: not now";
    }

    // RaidResults.title (TableHost.swift): VICTORY, RAID OVER (the host ended it) or DEFEAT.
    internal static string RaidTitle(RaidOutcome outcome) => outcome switch
    {
        RaidOutcome.Victory => "VICTORY",
        RaidOutcome.Ended => "RAID OVER",
        _ => "DEFEAT"
    };

    // The results card's title and score (PlayerView.swift, `outcome`).
    internal static string RaidResult(PhaseChange phase) => $"{RaidTitle(phase.Outcome)}   ·   Score: {Grouped(phase.Score)}";
}

internal sealed partial class DesktopGame
{
    // The card each of my casts played, by cast id, so a refusal names it.
    readonly Dictionary<ulong, uint> castCards = [];

    void NoteCast(ulong id, uint card)
    {
        if (castCards.Count >= 256) castCards.Clear(); // answers that never came
        castCards[id] = card;
    }

    string CastRefusedText(CastResult result)
    {
        uint card = castCards.Remove(result.CastId, out uint id) ? id : 0;
        return PlayerText.CastRefused(result.Outcome, card == 0 ? null : catalog.Name(card), catalog.Target(card), card != 0 && card == catalog.Interrupt);
    }

    string TourneyCastRefusedText(TourneyCastResult result)
    {
        uint card = castCards.Remove(result.CastId, out uint id) ? id : 0;
        return PlayerText.TourneyCastRefused(result.Status, card == 0 ? null : catalog.Name(card));
    }
}
