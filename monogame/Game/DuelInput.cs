using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Input;
using Runeraid.V1;

namespace RuneRaid;

internal sealed partial class DesktopGame
{
    sealed class DuelPress(Point start, double time, uint card, int hero, Point size)
    {
        internal readonly Point Start = start, Size = size;
        internal readonly uint Card = card;
        internal readonly int Hero = hero;
        readonly Queue<(double Time, int Y)> samples = new([(time, start.Y)]);
        internal bool Dragging;
        internal Point Translation;
        internal float VerticalVelocity; // In screen coordinates an upward velocity is negative.

        internal void Move(Point point, double now)
        {
            Translation = point - Start;
            Dragging |= Translation.ToVector2().LengthSquared() >= 8 * 8;
            while (samples.Count > 0 && (samples.Count >= 32 || now - samples.Peek().Time > .1)) samples.Dequeue();
            VerticalVelocity = samples.TryPeek(out var first) && now > first.Time
                ? (float)((point.Y - first.Y) / (now - first.Time)) : 0;
            samples.Enqueue((now, point.Y));
        }

        internal bool Flung => Translation.Y < -90 || Translation.Y + VerticalVelocity * .2 < -260;
    }

    readonly List<(Rectangle Box, uint Card)> duelCards = [];
    NativeArenaBot? targetRules;
    DuelPress? duelPress;
    int lastOpponent = -1, lastAimTarget = -1;
    double nextDuelAim;
    bool PlayingDuel => duel != null && !ModalOpen && (page is Page.Arena or Page.Duel ||
        page == Page.Tournament && !spectating && tournamentPhase == TourneyPhase.Live);

    void ResetDuelInput()
    {
        duelPress = null;
        lastOpponent = lastAimTarget = -1;
        nextDuelAim = 0;
        dragMarks.Clear(); sameCasts.Clear();
        ResetDuelFeedback();
    }

    int DuelTarget(uint card, int? drop = null)
    {
        if (!PlayingDuel || duel == null) return -1;
        int me = (int)slot;
        if (classes.Length == 2) return drop == null || drop == (me ^ 1) ? me ^ 1 : -1;
        if (classes.Length != 4 || me is < 0 or > 3) return -1;

        targetRules ??= new NativeArenaBot(4, true);
        int partner = me ^ 1;
        bool Down(int seat) => duel.Heroes.FirstOrDefault(h => h.Slot == seat)?.KnockedOut == true;
        bool Opponent(int seat) => seat is >= 0 and < 4 && seat / 2 != me / 2 && !Down(seat);
        switch (targetRules.Aim(card))
        {
            case NativeArenaBot.CardAim.Opponent:
                if (drop is int chosen) return Opponent(chosen) ? chosen : -1;
                if (Opponent(lastOpponent)) return lastOpponent;
                int preferred = targetRules.Target(duel, me, card);
                if (Opponent(preferred)) return preferred;
                int first = me < 2 ? 2 : 0;
                return Opponent(first) ? first : Opponent(first + 1) ? first + 1 : -1;
            case NativeArenaBot.CardAim.Partner:
                return (drop == null || drop == partner) && !Down(partner) ? partner : -1;
            case NativeArenaBot.CardAim.Revive:
                return (drop == null || drop == partner) && Down(partner) ? partner : -1;
            case NativeArenaBot.CardAim.Me:
                return drop == null || drop == me ? me : -1;
            case NativeArenaBot.CardAim.MeOrPartner:
                if (drop == null || drop == me) return me;
                return drop == partner && !Down(partner) ? partner : -1;
            default: return -1;
        }
    }

    // The card flight's drag marks: per card I let go from a drag, when (duelNow, ms). My first input for the card uses the
    // mark up (it doesn't fly, however late the hit comes back), up to DuelEffects.CastDragMarkKeepMs; a tap drops it.
    readonly Dictionary<uint, long> dragMarks = [];
    // Per card and caster, when the last input of mine came (flown or not): the same cast within CardFlightRepeatMs once.
    readonly Dictionary<(uint Card, int Caster), long> sameCasts = [];
    // The card flight's clock (ms); checks set it.
    internal Func<long> duelNow = static () => Environment.TickCount64;

    void CastDuelCard(uint card, int? drop = null, bool dragged = false)
    {
        if (!PlayingDuel || duel?.Hand.Contains(card) != true) return;
        int target = DuelTarget(card, drop);
        if (target < 0) { Notify("Not now"); return; }
        if (dragged) dragMarks[card] = duelNow(); else dragMarks.Remove(card);
        if (classes.Length == 4 && target / 2 != slot / 2) lastOpponent = target;
        selected = card;
        CastAt(target, true);
    }

    void TapDuelCard(uint card)
    {
        if (!PlayingDuel || duel?.Hand.Contains(card) != true) return;
        if (classes.Length == 4) CastDuelCard(card);
        else selected = selected == card ? 0 : card;
    }

    int HeroUnder(Point point) => heroTiles.FindIndex(box => box.Contains(point));

    // Return true only for a gesture owned by the duel. Menus and the Raid hand keep their own input.
    bool HandleDuelPointer(Point point, ButtonState previous, ButtonState current, double now)
    {
        if (!PlayingDuel) { duelPress = null; return false; }
        if (current == ButtonState.Pressed && previous == ButtonState.Released)
        {
            uint card = duelCards.Find(item => item.Box.Contains(point)).Card;
            int hero = HeroUnder(point);
            if (card == 0 && (classes.Length != 2 || hero != ((int)slot ^ 1))) return false;
            duelPress = new(point, now, card, hero, new(menuWidth, menuHeight));
            if (card != 0) sound?.Cue("ui.card.pickup");
            return true;
        }

        if (duelPress is not { } press) return false;
        if (press.Size != new Point(menuWidth, menuHeight) || (press.Card != 0 && duel?.Hand.Contains(press.Card) != true))
        {
            // Cancelled with no cast (a resize, the card left the hand): a dragged card goes back.
            if (press.Dragging && press.Card != 0) sound?.Cue("ui.card.return");
            EndDuelAim();
            duelPress = null;
            return true;
        }

        bool wasDragging = press.Dragging;
        press.Move(point, now);
        if (!wasDragging && press.Dragging && press.Card != 0) sound?.Cue("ui.card.drag");
        int over = HeroUnder(point);
        if (current == ButtonState.Pressed)
        {
            if (press.Dragging && press.Card != 0 && now >= nextDuelAim)
            {
                int target = classes.Length == 4 && over >= 0 ? over : DuelTarget(press.Card);
                if (target >= 0)
                {
                    float progress = classes.Length == 2 ? -press.Translation.Y / 150f :
                        over >= 0 ? 1 : press.Translation.ToVector2().Length() / 150f;
                    SendDuelAim(press.Card, target, Math.Clamp(progress, 0, 1));
                    nextDuelAim = now + .067;
                    lastAimTarget = target;
                }
            }
            return true;
        }
        duelPress = null;
        uint casts = castId;
        if (press.Card == 0)
        {
            if (!press.Dragging && selected != 0 && over == press.Hero) CastDuelCard(selected);
        }
        else if (!press.Dragging) TapDuelCard(press.Card);
        else if (classes.Length == 4 && over >= 0) CastDuelCard(press.Card, over, dragged: true);
        else if (press.Flung || (classes.Length == 2 && over == ((int)slot ^ 1))) CastDuelCard(press.Card, dragged: true);
        // A drag let go with no cast: the card goes back (a cast played ui.card.cast in CastAt).
        if (press.Card != 0 && press.Dragging && castId == casts) sound?.Cue("ui.card.return");
        EndDuelAim();
        return true;
    }

    void EndDuelAim()
    {
        if (lastAimTarget >= 0) SendDuelAim(0, lastAimTarget, 0);
        lastAimTarget = -1;
        nextDuelAim = 0;
    }

    void SendDuelAim(uint card, int target, float progress)
    {
        if (page == Page.Arena) session?.Send(new() { ArenaAim = new() { CardId = card, Progress = progress } });
        else if (page == Page.Tournament) events?.Send(new() { TourneyAim = new() {
            CardId = card, TargetSlot = (uint)target, Progress = (uint)(progress * 1000) } });
    }
}
