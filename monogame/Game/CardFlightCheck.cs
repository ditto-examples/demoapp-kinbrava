using System.Runtime.InteropServices;
using Microsoft.Xna.Framework;

namespace RuneRaid;

/// The card flight on the desktop (cpp/fx cardFlies and cardFlightAt through rrfx.h): my card cast without a drag flies from
/// its rest box in the hand to its target's anchor, up along a slight arc, shrinking and fading, and is gone after
/// 240 ms; a drag-released cast (its mark kept up to 3 s), the same cast again within 100 ms, someone else's cast and the
/// reduced level fly nothing; two at once at most. The C# copies of rrfx.h's constants are checked against the header and
/// against the module's behaviour. Headless.
internal static class CardFlightCheck
{
    static void Expect(bool ok, string what)
    {
        if (!ok) throw new InvalidDataException("cardFlight: " + what);
    }

    public static void Run()
    {
        Expect(Marshal.SizeOf<DuelEffects.CardFlight>() == 24, "DuelEffects.CardFlight matches rrfx_card_flight (24 bytes)");
        using var fx = new DuelEffects();
        fx.Configure(false);
        // Slot 0 (me) at the bottom, slot 1 (the opponent) at the top: screen space, y down.
        fx.Layout([new Rectangle(80, 520, 60, 60), new Rectangle(180, 80, 60, 60)], 0);
        var home = new Rectangle(100, 600, 90, 130);

        // The C# copies of rrfx.h's constants: the header's values, and the module behaves by them.
        // Outside the repo (a published build elsewhere) the header isn't there: that comparison is skipped, with a note.
        if (Header() is { } header)
        {
            Expect(header["RRFX_MAX_CARD_FLIGHTS"] == DuelEffects.MaxCardFlights, "MaxCardFlights is rrfx.h's");
            Expect(header["RRFX_CAST_ORIGIN_KEEP_MS"] == DuelEffects.CastOriginKeepMs, "CastOriginKeepMs is rrfx.h's");
            Expect(header["RRFX_CAST_DRAG_MARK_KEEP_MS"] == DuelEffects.CastDragMarkKeepMs, "CastDragMarkKeepMs is rrfx.h's");
            Expect(header["RRFX_CARD_FLIGHT_REPEAT_MS"] == DuelEffects.CardFlightRepeatMs, "CardFlightRepeatMs is rrfx.h's");
            Expect(header["RRFX_CARD_FLIGHT_MS"] == DuelEffects.CardFlightMs, "CardFlightMs is rrfx.h's");
        }
        else Console.WriteLine("cardFlight: cpp/fx/include/rrfx.h not found above " + AppContext.BaseDirectory +
                               ": the header comparison is skipped; the behaviour checks still run");
        Expect(DuelEffects.CastDragMarkKeepMs > DuelEffects.CastOriginKeepMs, "a drag mark outlives the bolt origin");

        // Which casts fly: mine not let go from a drag (a TourneyHit 4, a TourneyAssist 5), at the full level.
        Expect(fx.CardFlies(4, 0, 0, false, -1, -1), "my tap-cast hit flies");
        Expect(fx.CardFlies(5, 0, 0, false, -1, -1), "my partner card flies");
        Expect(!fx.CardFlies(4, 0, 0, false, 0, -1), "a drag-released cast doesn't fly");
        Expect(!fx.CardFlies(4, 0, 0, false, 800, -1), "a drag-released cast whose hit comes back at 800 ms doesn't fly");
        Expect(!fx.CardFlies(4, 0, 0, false, DuelEffects.CastDragMarkKeepMs - 1, -1), "a drag mark holds until its limit");
        Expect(fx.CardFlies(4, 0, 0, false, DuelEffects.CastDragMarkKeepMs, -1), "a stale drag mark doesn't hold");
        Expect(!fx.CardFlies(4, 0, 0, false, -1, DuelEffects.CardFlightRepeatMs - 1), "the same cast again doesn't fly");
        Expect(fx.CardFlies(4, 0, 0, false, -1, DuelEffects.CardFlightRepeatMs), "the same card later flies");
        Expect(!fx.CardFlies(4, 1, 0, false, -1, -1), "the opponent's cast doesn't fly");
        Expect(!fx.CardFlies(4, 0, -1, false, -1, -1), "a watched cast doesn't fly");
        Expect(!fx.CardFlies(4, 0, 0, true, -1, -1), "a poison tick doesn't fly");

        fx.Fly(7, home, 1);
        fx.Fly(7, home, 1); // an "all" card's second hit, before the next step: still one flight
        Expect(fx.Flying == 1, "one flight per cast");
        Expect(fx.FlightAt(0, out uint card, out var box, out float alpha) && card == 7, "the flight is drawn");
        Expect(box.Center == home.Center && box.Size == home.Size && alpha == 1, $"it starts on the card at full size ({box})");
        var start = home.Center.ToVector2();
        var end = new Vector2(210, 110);
        fx.Step(.04f); fx.Step(.04f); fx.Step(.04f); // 120 ms
        Expect(fx.FlightAt(0, out _, out box, out alpha), "still flying at 120 ms");
        float p = fx.FlightProgress(0);
        var line = start + (end - start) * p; // the straight line at the module's progress
        Expect(p > .5f && p < 1 && box.Width < home.Width && alpha == 1, $"past halfway, smaller ({box}, {p})");
        Expect(Math.Abs(box.Center.X - line.X) <= 1, $"on the line across ({box.Center} vs {line})");
        Expect(box.Center.Y < line.Y - 1, $"above the straight line (y-up arc) ({box.Center} vs {line})");
        fx.Step(.119f); // 239 ms
        Expect(fx.FlightAt(0, out _, out _, out _), "still flying at 239 ms");
        fx.Step(.001f); // 240 ms: CardFlightMs
        Expect(!fx.FlightAt(0, out _, out _, out _) && fx.Flying == 0, $"gone at {DuelEffects.CardFlightMs} ms");

        // Two at once: a third takes the oldest's place.
        fx.Fly(1, home, 1); fx.Step(.01f);
        fx.Fly(2, home, 1); fx.Step(.01f);
        fx.Fly(3, home, 1);
        Expect(fx.Flying == DuelEffects.MaxCardFlights, $"at most {DuelEffects.MaxCardFlights}");
        var cards = new HashSet<uint>();
        for (int i = 0; i < DuelEffects.MaxCardFlights; i++) if (fx.FlightAt(i, out card, out _, out _)) cards.Add(card);
        Expect(cards.SetEquals([2u, 3u]), $"the oldest went ({string.Join(",", cards)})");

        // Reduced: the flights stop and none starts; a reset stops them too.
        fx.Configure(true);
        Expect(fx.Flying == 0 && !fx.CardFlies(4, 0, 0, false, -1, -1), "reduced flies nothing");
        fx.Configure(false);
        fx.Fly(4, home, 1);
        fx.Reset();
        Expect(fx.Flying == 0, "a reset stops the flights");
        Console.WriteLine("cardFlight: my undragged cast flies from its card to its target (arc, shrink, fade, 240 ms), at most two; drag (3 s mark), the same cast within 100 ms, others, poison and reduced fly nothing; constants match rrfx.h where it is found");
    }

    // rrfx.h's `static const int32_t RRFX_… = n;` lines, found from the binary's folder up to the repo's cpp/fx; null when
    // the binary isn't inside the repo.
    static Dictionary<string, int>? Header()
    {
        for (var dir = new DirectoryInfo(AppContext.BaseDirectory); dir != null; dir = dir.Parent)
        {
            var path = Path.Combine(dir.FullName, "cpp", "fx", "include", "rrfx.h");
            if (!File.Exists(path)) continue;
            var values = new Dictionary<string, int>();
            foreach (System.Text.RegularExpressions.Match m in System.Text.RegularExpressions.Regex.Matches(File.ReadAllText(path),
                         @"static const int32_t (RRFX_\w+) = (-?\d+);"))
                values[m.Groups[1].Value] = int.Parse(m.Groups[2].Value);
            return values;
        }
        return null;
    }
}
