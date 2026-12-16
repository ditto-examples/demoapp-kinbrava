using static RuneRaid.SoundNative;

namespace RuneRaid;

/// A tournament phone's result sting, once per tournament and match id (the shared `rrsfx_stings*`; a booth correction or
/// the same result read again later plays nothing). Holds the rule's native state; one per game, used from the game thread.
/// Twins: Swift `TourneyResultSting` (RRFormat), Kotlin's facade over the same C API.
internal sealed class TourneyStings : IDisposable
{
    nint stings = rrsfx_stings_new();

    /// The cue id to play the first time (won → sting.victory, lost → sting.defeat), else null.
    internal string? Next(string tournament, string match, bool won)
    {
        int cue = rrsfx_stings_next(stings, tournament, match, B(won));
        return cue >= 0 && cue < CueIds.Count ? CueIds[cue] : null;
    }

    public void Dispose()
    {
        rrsfx_stings_free(stings);
        stings = 0;
    }
}
