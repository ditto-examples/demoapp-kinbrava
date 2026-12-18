using System.Runtime.InteropServices;
using Microsoft.Xna.Framework;
using Runeraid.V1;

namespace RuneRaid;

// All structs match cpp/fx/include/rrfx.h. Native C bool fields occupy a single byte.
internal sealed unsafe partial class DuelEffects : IDisposable
{
    [StructLayout(LayoutKind.Sequential)]
    internal struct Drawable
    {
        public int Shape, Layer;
        public float X, Y, Radius, Thickness;
        public int Segments;
        public uint Rgb;
        public float Alpha, Scale;
        public nint Text;
        public float TextSize;
    }
    [StructLayout(LayoutKind.Sequential)]
    struct Anchor { public int Slot; public float X, Y, Radius; public int Layer; public byte IsMe; }
    [StructLayout(LayoutKind.Sequential)]
    struct Input
    {
        public long Seq;
        public int Source, Caster, Target, Aimed;
        public nint Label;
        public int Element, Amount;
        public byte Weakness, Blocked, KnockedOut, Poison, Siphon;
        public int Reflected, SelfEffect, Healed, Power;
        public byte Revived, Shielded, Guarded;
    }

    [LibraryImport("rrfx")] private static partial nint rrfx_engine_new();
    [LibraryImport("rrfx")] private static partial void rrfx_engine_free(nint engine);
    [LibraryImport("rrfx")] private static partial void rrfx_reset(nint engine);
    [LibraryImport("rrfx")] private static partial void rrfx_set_level(nint engine, int reduced);
    [LibraryImport("rrfx")] private static partial Input rrfx_input_defaults();
    [LibraryImport("rrfx", StringMarshalling = StringMarshalling.Utf8)] private static partial int rrfx_element_from(string name);
    [LibraryImport("rrfx")] private static partial void rrfx_set_anchors(nint engine, Anchor* anchors, int count);
    [LibraryImport("rrfx")] private static partial void rrfx_push(nint engine, in Input input);
    [LibraryImport("rrfx")] private static partial void rrfx_step(nint engine, float delta);
    [LibraryImport("rrfx")] private static partial int rrfx_frame(nint engine);
    [LibraryImport("rrfx")] private static partial byte rrfx_drawable_at(nint engine, int index, out Drawable drawable);
    [LibraryImport("rrfx")] private static partial int rrfx_map(in Input input, Event* output, int cap);
    [LibraryImport("rrfx")] private static partial void rrfx_card_flight_at(float sx, float sy, float ex, float ey, float ageMs, int level, out CardFlight flight);
    [LibraryImport("rrfx")] private static partial byte rrfx_card_flies(int source, int caster, int mySlot, byte poison, float dragMarkAgeMs,
        float sinceSameCastMs, int level);

    // rrfx_card_flight { float x, y, scale, alpha, progress; bool done; }: 24 bytes.
    [StructLayout(LayoutKind.Sequential)]
    internal struct CardFlight { public float X, Y, Scale, Alpha, Progress; public byte Done; }

    // rrfx.h's RRFX_MAX_CARD_FLIGHTS, RRFX_CARD_FLIGHT_MS, RRFX_CAST_ORIGIN_KEEP_MS, RRFX_CAST_DRAG_MARK_KEEP_MS and
    // RRFX_CARD_FLIGHT_REPEAT_MS (C header constants, not symbols): CardFlightCheck pins them against the header.
    internal const int MaxCardFlights = 2, CardFlightMs = 240, CastOriginKeepMs = 600, CastDragMarkKeepMs = 3000, CardFlightRepeatMs = 100;

    // The card flights (cpp/fx cardFlightAt): my card cast without a drag flies from its hand spot to its target. A fixed
    // array made once; screen space (y down); Age in milliseconds, stepped with the effects.
    struct Flight { public uint Card; public Vector2 From, To; public Point Size; public float AgeMs; public bool Active; }
    readonly Flight[] flights = new Flight[MaxCardFlights];
    // Each hero's anchor centre from the last Layout (screen space; Width 0: no hero there).
    readonly Rectangle[] anchorBoxes = new Rectangle[8];
    bool reduced;

    // rrfx_event { int64 seq; int32 kind, actor, target, element; bool weakness, pop_only; }: 32 bytes on 64-bit.
    [StructLayout(LayoutKind.Sequential)]
    internal struct Event { public long Seq; public int Kind, Actor, Target, Element; public byte Weakness, PopOnly; }

    const int SoundEvents = 4;
    nint engine = rrfx_engine_new();
    long seq;
    // Game sound: each pushed input's effect events (rrfx_map) go to the player (kind, element, weakness, popOnly), so a
    // hit is heard as it is drawn (Swift FxEngine.soundSink). A cast plays nothing here: the card's own ui.card.cast did.
    readonly Action<int, int, bool, bool>? sound;
    // rrfx_map's out buffer, held here: no allocation per hit.
    Event* events = (Event*)NativeMemory.AllocZeroed((nuint)(sizeof(Event) * SoundEvents));

    internal DuelEffects(Action<int, int, bool, bool>? sound = null) => this.sound = sound;
    public void Configure(bool reduced)
    {
        this.reduced = reduced;
        rrfx_set_level(engine, reduced ? 1 : 0);
        if (reduced) StopFlights();
    }
    public void Reset() { rrfx_reset(engine); StopFlights(); }
    public void Layout(IReadOnlyList<Rectangle> tiles, int owner)
    {
        var anchors = stackalloc Anchor[tiles.Count];
        for (int i = 0; i < anchorBoxes.Length; i++) anchorBoxes[i] = i < tiles.Count ? tiles[i] : Rectangle.Empty;
        for (int i = 0; i < tiles.Count; i++)
            anchors[i] = new Anchor
            {
                Slot = i,
                X = tiles[i].Center.X,
                Y = -tiles[i].Center.Y,
                Radius = tiles[i].Width * 0.32f,
                IsMe = (byte)(i == owner ? 1 : 0)
            };
        rrfx_set_anchors(engine, anchors, tiles.Count);
    }
    public void Push(Envelope e, Catalog catalog)
    {
        var input = rrfx_input_defaults();
        uint card;
        if (e.TourneyHit is { } hit)
        {
            card = hit.CardId;
            input.Source = 4;
            input.Caster = (int)hit.CasterSlot;
            input.Target = (int)hit.TargetSlot;
            input.Aimed = hit.HasAimedSlot ? (int)hit.AimedSlot : -1;
            input.Amount = (int)hit.Damage;
            input.Weakness = Convert.ToByte(hit.Weakness);
            input.Blocked = Convert.ToByte(hit.Blocked);
            input.KnockedOut = Convert.ToByte(hit.KnockedOut);
            input.Poison = Convert.ToByte(hit.Poison);
            input.Reflected = Convert.ToByte(hit.Reflected);
        }
        else if (e.TourneyAssist is { } assist)
        {
            card = assist.CardId;
            input.Source = 5;
            input.Caster = (int)assist.CasterSlot;
            input.Target = (int)assist.TargetSlot;
            input.Healed = (int)assist.Healed;
            input.Power = (int)assist.Power;
            input.Revived = Convert.ToByte(assist.Revived);
            input.Shielded = Convert.ToByte(assist.Shielded);
            input.Guarded = Convert.ToByte(assist.Guarded);
        }
        else return;
        input.Seq = ++seq;
        input.Element = rrfx_element_from(catalog.Element(card));
        input.Label = Marshal.StringToCoTaskMemUTF8(catalog.Name(card));
        try
        {
            rrfx_push(engine, in input);
            if (sound != null && events != null)
            {
                int n = Math.Min(rrfx_map(in input, events, SoundEvents), SoundEvents);
                for (int i = 0; i < n; i++) sound(events[i].Kind, events[i].Element, events[i].Weakness != 0, events[i].PopOnly != 0);
            }
        }
        finally { Marshal.FreeCoTaskMem(input.Label); }
    }

    public void Step(float delta)
    {
        rrfx_step(engine, Math.Min(delta, 0.05f));
        for (int i = 0; i < flights.Length; i++)
        {
            if (!flights[i].Active) continue;
            flights[i].AgeMs += delta * 1000;
            rrfx_card_flight_at(0, 0, 0, 0, flights[i].AgeMs, reduced ? 1 : 0, out var f);
            if (f.Done != 0) flights[i].Active = false;
        }
    }

    /// Whether a cast of `caster`'s card starts a flight (rrfx_card_flies: my card at the full level, not let go from a drag,
    /// not the same cast again). `source` is RRFX_SOURCE_* (4 a TourneyHit, 5 a TourneyAssist); `mySlot` -1 while watching;
    /// `dragMarkAgeMs` how long ago the card was let go from a drag (the mark my first input for it uses up), and
    /// `sinceSameCastMs` since the last input of this card by this caster, both -1 for none.
    public bool CardFlies(int source, int caster, int mySlot, bool poison, float dragMarkAgeMs, float sinceSameCastMs) =>
        rrfx_card_flies(source, caster, mySlot, (byte)(poison ? 1 : 0), dragMarkAgeMs, sinceSameCastMs, reduced ? 1 : 0) != 0;

    /// Starts `card`'s flight from `home` (its rest box in the hand) to `target`'s anchor; a third takes the oldest's place.
    /// One flight per cast: a card that hits both opponents reports a hit each before the next step.
    public void Fly(uint card, Rectangle home, int target)
    {
        if (target < 0 || target >= anchorBoxes.Length || anchorBoxes[target].Width <= 0) return;
        for (int i = 0; i < flights.Length; i++)
            if (flights[i].Active && flights[i].Card == card && flights[i].AgeMs == 0) return;
        int pick = 0;
        for (int i = 0; i < flights.Length; i++)
        {
            if (!flights[i].Active) { pick = i; break; }
            if (flights[i].AgeMs > flights[pick].AgeMs) pick = i;
        }
        flights[pick] = new Flight
        {
            Card = card, From = home.Center.ToVector2(), To = anchorBoxes[target].Center.ToVector2(), Size = home.Size, AgeMs = 0, Active = true
        };
    }

    public void StopFlights()
    {
        for (int i = 0; i < flights.Length; i++) flights[i].Active = false;
    }

    /// The flight in slot `index` now (MaxCardFlights slots): its card, its box (screen space) and alpha 0..1; false when
    /// that slot has none. The rule (path, arc, scale, fade) is rrfx_card_flight_at's, in its y-up space.
    public bool FlightAt(int index, out uint card, out Rectangle box, out float alpha)
    {
        card = 0; box = Rectangle.Empty; alpha = 0;
        if (index < 0 || index >= flights.Length || !flights[index].Active) return false;
        ref readonly var f = ref flights[index];
        rrfx_card_flight_at(f.From.X, -f.From.Y, f.To.X, -f.To.Y, f.AgeMs, reduced ? 1 : 0, out var at);
        if (at.Done != 0) return false;
        int w = Math.Max(1, (int)MathF.Round(f.Size.X * at.Scale)), h = Math.Max(1, (int)MathF.Round(f.Size.Y * at.Scale));
        card = f.Card;
        box = new Rectangle((int)MathF.Round(at.X) - w / 2, (int)MathF.Round(-at.Y) - h / 2, w, h);
        alpha = at.Alpha;
        return true;
    }

    /// Checks: the module's progress 0..1 of the flight in slot `index` (0 when that slot has none).
    internal float FlightProgress(int index)
    {
        if (index < 0 || index >= flights.Length || !flights[index].Active) return 0;
        ref readonly var f = ref flights[index];
        rrfx_card_flight_at(f.From.X, -f.From.Y, f.To.X, -f.To.Y, f.AgeMs, reduced ? 1 : 0, out var at);
        return at.Progress;
    }

    /// Checks: the flights in the air.
    internal int Flying
    {
        get { int n = 0; foreach (var f in flights) if (f.Active) n++; return n; }
    }
    public void Draw(Action<Drawable> draw)
    {
        int count = rrfx_frame(engine);
        for (int i = 0; i < count; i++)
            if (rrfx_drawable_at(engine, i, out var primitive) != 0) draw(primitive);
    }
    public void Dispose()
    {
        rrfx_engine_free(engine);
        engine = 0;
        NativeMemory.Free(events);
        events = null;
    }
}
