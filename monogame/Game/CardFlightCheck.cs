using System.Runtime.InteropServices;
using Microsoft.Xna.Framework;

namespace RuneRaid;

/// The card flight on the desktop (cpp/fx cardFlies and cardFlightAt through rrfx.h): my card cast without a drag flies from
/// its rest box in the hand to its target's anchor, up along a slight arc, shrinking and fading, and is gone after
/// 240 ms; a drag-released cast, someone else's cast and the reduced level fly nothing; two at once at most. Headless.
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

        // Which casts fly: mine not let go from a drag (a TourneyHit 4, a TourneyAssist 5), at the full level.
        Expect(fx.CardFlies(4, 0, 0, false, false), "my tap-cast hit flies");
        Expect(fx.CardFlies(5, 0, 0, false, false), "my partner card flies");
        Expect(!fx.CardFlies(4, 0, 0, false, true), "a drag-released cast doesn't fly");
        Expect(!fx.CardFlies(4, 1, 0, false, false), "the opponent's cast doesn't fly");
        Expect(!fx.CardFlies(4, 0, -1, false, false), "a watched cast doesn't fly");
        Expect(!fx.CardFlies(4, 0, 0, true, false), "a poison tick doesn't fly");

        fx.Fly(7, home, 1);
        fx.Fly(7, home, 1); // an "all" card's second hit, before the next step: still one flight
        Expect(fx.Flying == 1, "one flight per cast");
        Expect(fx.FlightAt(0, out uint card, out var box, out float alpha) && card == 7, "the flight is drawn");
        Expect(box.Center == home.Center && box.Size == home.Size && alpha == 1, $"it starts on the card at full size ({box})");
        var start = home.Center.ToVector2();
        var end = new Vector2(210, 110);
        fx.Step(.04f); fx.Step(.04f); fx.Step(.04f); // 120 ms
        Expect(fx.FlightAt(0, out _, out box, out alpha), "still flying at 120 ms");
        float along = (start.Y - box.Center.Y) / (start.Y - end.Y);
        float lineX = start.X + (end.X - start.X) * along;
        Expect(along > .5f && along < 1 && box.Width < home.Width && alpha == 1, $"past halfway, smaller ({box}, {along})");
        Expect(box.Center.X < lineX - 1, $"above the straight line (y-up arc) ({box.Center} vs x {lineX})");
        fx.Step(.04f); fx.Step(.04f); fx.Step(.04f); fx.Step(.01f); // 250 ms
        Expect(!fx.FlightAt(0, out _, out _, out _) && fx.Flying == 0, "gone after 240 ms");

        // Two at once: a third takes the oldest's place.
        fx.Fly(1, home, 1); fx.Step(.01f);
        fx.Fly(2, home, 1); fx.Step(.01f);
        fx.Fly(3, home, 1);
        Expect(fx.Flying == 2, "at most two");
        var cards = new HashSet<uint>();
        for (int i = 0; i < DuelEffects.MaxCardFlights; i++) if (fx.FlightAt(i, out card, out _, out _)) cards.Add(card);
        Expect(cards.SetEquals([2u, 3u]), $"the oldest went ({string.Join(",", cards)})");

        // Reduced: the flights stop and none starts; a reset stops them too.
        fx.Configure(true);
        Expect(fx.Flying == 0 && !fx.CardFlies(4, 0, 0, false, false), "reduced flies nothing");
        fx.Configure(false);
        fx.Fly(4, home, 1);
        fx.Reset();
        Expect(fx.Flying == 0, "a reset stops the flights");
        Console.WriteLine("cardFlight: my undragged cast flies from its card to its target (arc, shrink, fade, 240 ms), at most two; drag, others, poison and reduced fly nothing");
    }
}
