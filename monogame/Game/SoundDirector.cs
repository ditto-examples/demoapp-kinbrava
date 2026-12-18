using static RuneRaid.SoundNative;

namespace RuneRaid;

// Game sound on the desktop: a thin C# face on the shared C++ Director (cpp/sfx, rrsfx.h). The Director makes every
// playback decision (which voice starts, at what gain, every fade and duck step, SOUND off); SoundPlayer carries the
// commands out. The SOUND settings rules (defaults, step, switch parsing, stingAudible) are rrsfx's too. Nothing here
// decides. Twins: Swift `SoundDirector` / `SoundSettings` (RRFormat).

/// SOUND: ON/OFF and the Master, Music and Effects sliders 0…100.
internal readonly record struct SoundSettings(bool On, int Master, int Music, int Effects)
{
    /// RRSFX_DEFAULT_*: on, 80, 60, 80.
    internal static SoundSettings Default { get; } = new(true, DefaultMaster, DefaultMusic, DefaultEffects);

    /// One − or + on a slider (0 master, 1 music, 2 effects): value + delta (the screen passes ±SliderStep), clamped to
    /// 0…100 (rrsfx_slider_step).
    internal SoundSettings Stepped(int slider, int delta) => slider switch
    {
        0 => this with { Master = rrsfx_slider_step(Master, delta) },
        1 => this with { Music = rrsfx_slider_step(Music, delta) },
        2 => this with { Effects = rrsfx_slider_step(Effects, delta) },
        _ => throw new ArgumentOutOfRangeException(nameof(slider)),
    };

    /// The launch switches `RR_SOUND=on|off` (any case), `RR_MUSIC=<0-100>`, `RR_SFX=<0-100>`; anything else is logged as
    /// "sound switch ignored: RR_MUSIC=abc" and ignored (the Swift twin's words).
    internal SoundSettings WithSwitches(Func<string, string?> env, Action<string> log)
    {
        var s = this;
        if (env("RR_SOUND") is { } sound)
        {
            switch (rrsfx_parse_on(sound))
            {
                case 1: s = s with { On = true }; break;
                case 0: s = s with { On = false }; break;
                default: log($"sound switch ignored: RR_SOUND={sound}"); break;
            }
        }
        if (Pct(env, "RR_MUSIC", log) is { } music) s = s with { Music = music };
        if (Pct(env, "RR_SFX", log) is { } sfx) s = s with { Effects = sfx };
        return s;
    }

    static int? Pct(Func<string, string?> env, string name, Action<string> log)
    {
        if (env(name) is not { } raw) return null;
        int v = rrsfx_parse_pct(raw);
        if (v >= 0) return v;
        log($"sound switch ignored: {name}={raw}");
        return null;
    }

    /// A sting will be heard: SOUND on and Master and Music above 0 (rrsfx_sting_audible).
    internal bool StingAudible => rrsfx_sting_audible(B(On), Master, Music) != 0;
}

/// Owns one rrsfx_director (freed in Dispose). Not thread-safe: one per player, used from the game thread only. `now` is
/// the player's clock in ms.
internal sealed unsafe class SoundDirector : IDisposable
{
    nint director;
    readonly Command[] buffer = new Command[16];
    readonly List<Command> drained = new(16);

    public SoundDirector()
    {
        director = rrsfx_director_new();
        if (director == 0) throw new OutOfMemoryException("rrsfx_director_new");
    }

    public void Settings(SoundSettings s, long now) => rrsfx_director_settings(director, s.Master, s.Music, s.Effects, B(s.On), now);

    public void OtherAudio(bool on, long now) => rrsfx_director_other_audio(director, B(on), now);

    /// RRSFX_MUSIC_*; `wing` for a Raid room (balance.json's wing id).
    public void Music(int context, string? wing, long now) => rrsfx_director_music(director, context, wing, now);

    /// One rrfx effect event.
    public void Fx(int kind, int element, bool weakness, bool popOnly, long now) =>
        rrsfx_director_fx(director, kind, element, B(weakness), B(popOnly), now);

    /// A Ui, Effect or Sting cue by id; an unknown id (or a music cue) does nothing.
    public void Cue(string id, long now)
    {
        int index = rrsfx_cue_index(id);
        if (index >= 0) rrsfx_director_cue(director, index, now);
    }

    /// One Raid moment.
    public void Raid(RaidCue c, long now) => rrsfx_director_raid(director, c.Kind, c.Element, c.Weakness, now);

    public void Tick(long now) => rrsfx_director_tick(director, now);

    /// The player lost every voice: the current track starts again, fading in.
    public void Resume(long now) => rrsfx_director_resume(director, now);

    /// A fade or duck runs: keep ticking.
    public bool Busy => rrsfx_director_busy(director) != 0;

    /// Every command since the last drain, in order, 16 at a time until empty. The list is reused: it is valid until the
    /// next Drain (no allocation per frame).
    public List<Command> Drain()
    {
        drained.Clear();
        fixed (Command* output = buffer)
        {
            int n;
            while ((n = rrsfx_director_drain(director, output, buffer.Length)) > 0)
                for (int i = 0; i < n; i++) drained.Add(output[i]);
        }
        return drained;
    }

    public void Dispose()
    {
        if (director == 0) return;
        rrsfx_director_free(director);
        director = 0;
    }
}
