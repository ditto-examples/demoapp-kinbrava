using System.Globalization;
using System.Runtime.InteropServices;
using Microsoft.Xna.Framework.Audio;
using NVorbis;
using static RuneRaid.SoundNative;

namespace RuneRaid;

/// Game sound on the desktop: a thin MonoGame-audio player for the shared C++ Director (`SoundDirector`, cpp/sfx). The
/// screens say what happened (`Music`, `Fx`, `Cue`, `Raid`, `Apply`); the Director decides every start, gain, fade, duck
/// and stop; this only carries the commands out. Keeps no rules. Twins: Swift `SoundPlayer` (RRNet), Cocos
/// `SoundPlayer.cpp`.
///
/// - 6 one-shot voices (`SoundEffectInstance`) for effects, UI and stings; every such cue is decoded once here into a
///   16-bit PCM `SoundEffect`, so a hit never decodes. When all 6 are busy the oldest is stopped and reused.
/// - 2 music voices for crossfades: each streams its track from a `VorbisReader` into a `DynamicSoundEffectInstance`,
///   16384-frame buffers (about 370 ms each at 44.1 kHz; two queued at start, topped up to 3 by `BufferNeeded` and
///   `Update`, so about 1.1 s is queued), looping by seeking back to 0. Each voice keeps its own float and byte buffers,
///   reused for every buffer it submits. Decoding runs on the game thread in `Update` / `BufferNeeded`, never in a duel
///   event. A file that breaks while streaming (a read, seek or submit throws) stops its voice, and the cue is dropped
///   and logged once, like a missing file.
/// - Headless (`device: false`, or no audio hardware): the Director still runs and the commands are logged; nothing plays.
/// - The Director is touched only from the calling (game) thread: the API calls and `Update`. `BufferNeeded` (raised by
///   MonoGame's `FrameworkDispatcher.Update`, which `Game.Tick` calls) only feeds a voice, under that voice's lock.
/// - Desktop audio is OpenAL's shared device: no exclusive mode, no other-app detection.
internal sealed class SoundPlayer : IDisposable
{
    const int Frames = 4096;       // one-shot decode chunk
    const int MusicFrames = 16384; // one music buffer
    const int MusicBuffers = 3;    // music buffers kept queued
    const int LogCap = 512;

    readonly string assets;
    readonly bool log, echo;
    readonly Func<long> clock;
    readonly SoundDirector director = new();
    readonly List<string> lines = [];
    readonly HashSet<int> missing = [];
    readonly SoundEffect?[] effects;
    readonly Shot[] shots = new Shot[MaxVoices];
    readonly Track[] tracks = [new(), new()];
    int buffersNeeded;

    struct Shot { public SoundEffectInstance? Instance; public int Voice; public long StartedAt; }

    sealed class Track
    {
        public int Voice = -1;
        public int Cue = -1;
        public VorbisReader? Reader;
        public DynamicSoundEffectInstance? Instance;
        public int Rate, Channels;
        public float[] Floats = [];
        public byte[] Bytes = [];
    }

    /// `assets`: the directory holding `Sound/<cue>.ogg`. `device: false` or no audio hardware: headless. `log`: keep every
    /// command as a line in `Log` ("SOUND start v3 sfx.hit.fire g=0.26"), and print it to stdout unless `echo` is false
    /// (the game passes `log` for `RR_SOUND_LOG=1`). Without `log` no line is formatted. `clock`: ms, default
    /// `Environment.TickCount64`.
    internal SoundPlayer(string assets, bool device, bool log, Func<long>? clock = null, bool echo = true)
    {
        this.assets = assets;
        this.log = log;
        this.echo = echo;
        this.clock = clock ?? (() => Environment.TickCount64);
        for (int i = 0; i < shots.Length; i++) shots[i].Voice = -1;
        HasDevice = device && Probe();
        var ids = CueIds;
        effects = new SoundEffect?[ids.Count];
        for (int i = 0; i < ids.Count; i++)
        {
            var path = PathOf(ids[i]);
            if (!File.Exists(path))
            {
                Problem($"SOUND no file for {ids[i]}", i);
                continue;
            }
            if (CueAt(i).Category == CategoryMusic) continue; // streamed when it starts
            try
            {
                var (pcm, rate, channels) = Decode(path);
                if (HasDevice) effects[i] = new SoundEffect(pcm, rate, channels == 1 ? AudioChannels.Mono : AudioChannels.Stereo);
            }
            catch (Exception e) when (e is not OutOfMemoryException)
            {
                Problem($"SOUND could not decode {ids[i]}: {e.Message}", i);
            }
        }
    }

    /// Plays through MonoGame audio (else headless).
    internal bool HasDevice { get; }

    /// The last 512 lines: every command (with `log`) and every file problem.
    internal IReadOnlyList<string> Log => lines;

    /// Checks: scales every device volume (0 = run the voices silently).
    internal float DeviceVolume { get; set; } = 1f;

    /// Checks: the most music queued on a playing voice, in seconds (its pending buffers × `MusicFrames` / rate).
    internal double MusicQueuedSeconds
    {
        get
        {
            double most = 0;
            foreach (var t in tracks)
                lock (t)
                    if (t.Instance is { State: SoundState.Playing } d && t.Rate > 0)
                        most = Math.Max(most, d.PendingBufferCount * (double)MusicFrames / t.Rate);
            return most;
        }
    }

    /// Checks: how many times MonoGame raised `BufferNeeded` on a music voice.
    internal int BuffersNeeded => Volatile.Read(ref buffersNeeded);

    // ── What happened ────────────────────────────────────────────────────────────────────────────────────────────────

    internal void Apply(SoundSettings s) { director.Settings(s, clock()); Pump(); }

    /// RRSFX_MUSIC_* (and the wing for a Raid room); the same track again changes nothing.
    internal void Music(int context, string? wing) { director.Music(context, wing, clock()); Pump(); }

    /// A UI, card or sting cue by id ("ui.tap"); an unknown id does nothing.
    internal void Cue(string id) { director.Cue(id, clock()); Pump(); }

    /// One effect event from the duel.
    internal void Fx(int kind, int element, bool weakness, bool popOnly) { director.Fx(kind, element, weakness, popOnly, clock()); Pump(); }

    /// Raid moments, in order.
    internal void Raid(ReadOnlySpan<RaidCue> moments)
    {
        if (moments.IsEmpty) return;
        long now = clock();
        foreach (var m in moments) director.Raid(m, now);
        Pump();
    }

    /// Each frame: ticks the Director while a fade or duck runs, carries out its commands, and tops up a music voice to
    /// `MusicBuffers` queued.
    internal void Update()
    {
        if (director.Busy) director.Tick(clock());
        Pump();
        if (!HasDevice) return;
        foreach (var t in tracks)
            for (int i = 0; i < MusicBuffers && t.Reader is not null &&
                            t.Instance is { State: SoundState.Playing, PendingBufferCount: < MusicBuffers }; i++)
                Feed(t);
    }

    /// Window deactivated: nothing changes today (the desktop keeps playing). Kept for parity with the phones' hooks.
    internal void Pause() { }

    /// Window activated: nothing changes today (see `Pause`).
    internal void ResumeAudio() { }

    // ── Carrying out ─────────────────────────────────────────────────────────────────────────────────────────────────

    void Pump()
    {
        foreach (var c in director.Drain()) Run(c);
    }

    void Run(in Command c)
    {
        if (log) Record(Line(c));
        switch (c.Op)
        {
            case OpStart:
                if (!HasDevice || c.Cue < 0 || c.Cue >= effects.Length) return;
                if (c.Loop != 0) StartTrack(c.Cue, c.Voice, c.Gain); else StartShot(c.Cue, c.Voice, c.Gain);
                break;
            case OpGain:
                for (int i = 0; i < shots.Length; i++)
                    if (shots[i].Voice == c.Voice && shots[i].Instance is { } s) s.Volume = Volume(c.Gain);
                foreach (var t in tracks)
                    if (t.Voice == c.Voice && t.Instance is { } d) d.Volume = Volume(c.Gain);
                break;
            case OpStop:
                for (int i = 0; i < shots.Length; i++)
                    if (shots[i].Voice == c.Voice) StopShot(i);
                foreach (var t in tracks)
                    if (t.Voice == c.Voice) StopTrack(t);
                break;
            case OpStopAll:
                for (int i = 0; i < shots.Length; i++) StopShot(i);
                foreach (var t in tracks) StopTrack(t);
                break;
        }
    }

    /// "SOUND start v3 sfx.hit.fire g=0.26" (the Swift player's line).
    static string Line(in Command c)
    {
        var op = c.Op switch { OpStart => "start", OpGain => "gain", OpStop => "stop", OpStopAll => "stopAll", _ => "op" + c.Op };
        var cue = c.Op == OpStart && c.Cue >= 0 && c.Cue < CueIds.Count ? " " + CueIds[c.Cue] : "";
        return $"SOUND {op} v{c.Voice}{cue} g={c.Gain.ToString("0.00", CultureInfo.InvariantCulture)}";
    }

    void Record(string line)
    {
        if (lines.Count == LogCap) lines.RemoveAt(0);
        lines.Add(line);
        if (echo) Console.WriteLine(line);
    }

    /// A missing or undecodable file: logged once, at construction (stderr, and `Log` with `log`); the cue is skipped.
    void Problem(string line, int cue)
    {
        missing.Add(cue);
        Console.Error.WriteLine(line);
        if (log)
        {
            if (lines.Count == LogCap) lines.RemoveAt(0);
            lines.Add(line);
        }
    }

    float Volume(float gain) => Math.Clamp(gain * DeviceVolume, 0f, 1f);

    void StartShot(int cue, int voice, float gain)
    {
        if (effects[cue] is not { } effect) return; // missing: logged at construction
        int slot = -1;
        for (int i = 0; i < shots.Length && slot < 0; i++)
            if (shots[i].Instance is not { State: SoundState.Playing }) slot = i;
        if (slot < 0)
        {
            slot = 0;
            for (int i = 1; i < shots.Length; i++)
                if (shots[i].StartedAt < shots[slot].StartedAt) slot = i;
        }
        StopShot(slot);
        var instance = effect.CreateInstance();
        instance.Volume = Volume(gain);
        shots[slot] = new Shot { Instance = instance, Voice = voice, StartedAt = clock() };
        instance.Play();
    }

    void StopShot(int i)
    {
        if (shots[i].Instance is { } s)
        {
            s.Stop();
            s.Dispose();
        }
        shots[i] = new Shot { Voice = -1 };
    }

    void StartTrack(int cue, int voice, float gain)
    {
        if (missing.Contains(cue)) return;
        var t = Array.Find(tracks, x => x.Voice < 0) ?? tracks[0];
        StopTrack(t);
        VorbisReader reader;
        try { reader = new VorbisReader(PathOf(CueIds[cue])); }
        catch (Exception e) when (e is not OutOfMemoryException)
        {
            Problem($"SOUND could not open {CueIds[cue]}: {e.Message}", cue);
            return;
        }
        if (reader.Channels is < 1 or > 2)
        {
            Problem($"SOUND {CueIds[cue]} has {reader.Channels} channels", cue);
            reader.Dispose();
            return;
        }
        lock (t)
        {
            if (t.Instance is null || t.Rate != reader.SampleRate || t.Channels != reader.Channels)
            {
                t.Instance?.Dispose();
                t.Rate = reader.SampleRate;
                t.Channels = reader.Channels;
                t.Instance = new DynamicSoundEffectInstance(t.Rate, t.Channels == 1 ? AudioChannels.Mono : AudioChannels.Stereo);
                t.Instance.BufferNeeded += (_, _) =>
                {
                    Interlocked.Increment(ref buffersNeeded);
                    Feed(t);
                };
                t.Floats = new float[MusicFrames * t.Channels];
                t.Bytes = new byte[MusicFrames * t.Channels * sizeof(short)];
            }
            t.Voice = voice;
            t.Cue = cue;
            t.Reader = reader;
            t.Instance.Volume = Volume(gain);
            Feed(t);
            Feed(t);
            if (t.Reader is not null) t.Instance.Play(); // else the file broke in the first buffers: dropped
        }
    }

    /// One 16384-frame buffer from the voice's reader; at the end of the track it seeks back to 0 (a gapless loop). A read,
    /// seek or submit that throws (a corrupt or truncated file) stops the voice and drops the cue: logged once, never
    /// thrown into `Game.Tick`.
    void Feed(Track t)
    {
        lock (t)
        {
            if (t.Reader is not { } reader || t.Instance is not { } instance) return;
            try
            {
                int want = t.Floats.Length, got = 0;
                bool rewound = false;
                while (got < want)
                {
                    int n = reader.ReadSamples(t.Floats, got, want - got);
                    if (n > 0) { got += n; rewound = false; continue; }
                    if (rewound) break; // an empty track: never spin
                    reader.SamplePosition = 0;
                    rewound = true;
                }
                if (got == 0) return;
                ToPcm16(t.Floats.AsSpan(0, got), MemoryMarshal.Cast<byte, short>(t.Bytes.AsSpan()));
                instance.SubmitBuffer(t.Bytes, 0, got * sizeof(short));
            }
            catch (Exception e) when (e is not OutOfMemoryException)
            {
                int cue = t.Cue;
                reader.Dispose();
                t.Reader = null;
                t.Voice = -1;
                t.Cue = -1;
                instance.Stop();
                if (cue >= 0 && !missing.Contains(cue))
                    Problem($"SOUND could not stream {CueIds[cue]}: {e.Message}", cue);
            }
        }
    }

    static void StopTrack(Track t)
    {
        lock (t)
        {
            t.Voice = -1;
            t.Cue = -1;
            t.Instance?.Stop();
            t.Reader?.Dispose();
            t.Reader = null;
        }
    }

    // ── Files ────────────────────────────────────────────────────────────────────────────────────────────────────────

    string PathOf(string id) => Path.Combine(assets, "Sound", id + ".ogg");

    /// The whole file as interleaved 16-bit PCM.
    static (byte[] Pcm, int Rate, int Channels) Decode(string path)
    {
        using var reader = new VorbisReader(path);
        if (reader.Channels is < 1 or > 2) throw new InvalidDataException($"{reader.Channels} channels");
        var chunk = new float[Frames * reader.Channels];
        var pcm = new List<byte>((int)Math.Min(int.MaxValue / 2, Math.Max(0, reader.TotalSamples) * reader.Channels * 2));
        var shorts = new short[chunk.Length];
        int n;
        while ((n = reader.ReadSamples(chunk, 0, chunk.Length)) > 0)
        {
            ToPcm16(chunk.AsSpan(0, n), shorts);
            pcm.AddRange(MemoryMarshal.AsBytes(shorts.AsSpan(0, n)));
        }
        if (pcm.Count == 0) throw new InvalidDataException("no samples");
        return (pcm.ToArray(), reader.SampleRate, reader.Channels);
    }

    static void ToPcm16(ReadOnlySpan<float> input, Span<short> output)
    {
        for (int i = 0; i < input.Length; i++)
            output[i] = (short)Math.Clamp((int)MathF.Round(input[i] * 32767f), short.MinValue, short.MaxValue);
    }

    /// MonoGame audio opens (OpenAL's shared device); else headless, with one line.
    static bool Probe()
    {
        try
        {
            using var probe = new SoundEffect(new byte[4], 44100, AudioChannels.Mono);
            return true;
        }
        catch (Exception e) when (e is NoAudioHardwareException or TypeInitializationException or DllNotFoundException or InvalidOperationException)
        {
            Console.Error.WriteLine($"SOUND no audio device, headless: {e.Message}");
            return false;
        }
    }

    public void Dispose()
    {
        for (int i = 0; i < shots.Length; i++) StopShot(i);
        foreach (var t in tracks)
        {
            StopTrack(t);
            lock (t)
            {
                t.Instance?.Dispose();
                t.Instance = null;
            }
        }
        foreach (var e in effects) e?.Dispose();
        director.Dispose();
    }
}
