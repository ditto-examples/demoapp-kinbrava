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
    public void Configure(bool reduced) => rrfx_set_level(engine, reduced ? 1 : 0);
    public void Reset() => rrfx_reset(engine);
    public void Layout(IReadOnlyList<Rectangle> tiles, int owner)
    {
        var anchors = stackalloc Anchor[tiles.Count];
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

    public void Step(float delta) => rrfx_step(engine, Math.Min(delta, 0.05f));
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
