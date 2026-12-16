namespace RuneRaid;

// The duel's column, top to bottom: Message card · arena · hand · party. A port of Swift's ArenaLayout.split and
// ArenaDuelLayout.of (RRFormat ArenaStage.swift; Kotlin twin in android/net), same numbers, so the three renderers
// give the arena, the hand and the party the same share of the window.
internal readonly record struct ArenaSplit(int Message, int Backdrop, int Actions, int Hand, int Party);

internal readonly record struct ArenaDuelLayout(ArenaSplit Split, int ColumnWidth, int CardMaxWidth, int CardMaxHeight, bool Large)
{
    internal const int GapDp = 8, CardGapDp = 8, CardDefaultMaxDp = 132, CardMaxDp = 140, CardTallMaxDp = 176, CardMinDp = 72,
        LargeDp = 480, MaxColumnDp = 720, TabletSwDp = 720, GaugeDp = 28, GaugeLargeDp = 40, BackdropLargeMinDp = 200,
        BackdropShortMinDp = 80, MemberMinDp = GaugeDp + 60, MemberDp = 120, BackdropMinDp = 120, HandDp = 140 + 12,
        HandTightDp = 116 + 12, MessageCardHeight = 2 * 8 + 2 + 24 + 20;
    internal const float CardAspect = 1.4f, TabletArenaShare = .45f, Zoom = 1.6f, Shade = .45f;

    static int Round(float x) => (int)Math.Floor(x + .5f);

    internal static ArenaSplit SplitOf(int heightDp, int partySize, double fontScale, bool tight)
    {
        int members = Math.Max(1, partySize);
        int message = (int)Math.Floor(MessageCardHeight * fontScale + .5);
        int hand = tight ? HandTightDp : HandDp, actions = 0, fixedPart = message + actions + hand;
        int partyMin = members * MemberMinDp, party = members * MemberDp;
        if (heightDp - fixedPart - party < BackdropMinDp) party = Math.Max(partyMin, heightDp - fixedPart - BackdropMinDp);
        party = Math.Min(party, Math.Max(0, heightDp - fixedPart));
        int backdrop = Math.Max(0, heightDp - fixedPart - party);
        return new(message, backdrop, actions, heightDp - message - backdrop - actions - party, party);
    }

    internal static int LargeMemberDp(double fontScale) => (int)Math.Floor(86 + 58 * fontScale + .5);

    internal static ArenaDuelLayout Of(int widthDp, int heightDp, double messageScale, double fontScale, bool tight,
        int partySize = 1, bool fillWidth = false)
    {
        int column = fillWidth ? widthDp : Math.Min(widthDp, MaxColumnDp);
        int baseCardH = tight ? HandTightDp - 12 : HandDp - 12;
        int usable = heightDp - 3 * GapDp;
        var s = SplitOf(usable, partySize, messageScale, tight);
        if (column >= LargeDp)
        {
            int party = Math.Max(s.Party, LargeMemberDp(fontScale) * Math.Max(1, partySize));
            if (column > MaxColumnDp)
            {
                int cardW = (column - 3 * CardGapDp) / 4;
                int cardH = Round(cardW * CardAspect);
                int room = usable - s.Message - s.Actions - party;
                int handMax = room - Math.Max(BackdropLargeMinDp, Round(room * TabletArenaShare)) - 12;
                if (cardH > handMax) { cardH = handMax; cardW = Round(cardH / CardAspect); }
                if (cardH >= baseCardH)
                    return new(new(s.Message, room - (cardH + 12), s.Actions, cardH + 12, party), column, cardW, cardH, true);
            }
            int width = Legacy(column, Math.Min(CardMaxDp, (column - 3 * CardGapDp) / 4));
            int height = Math.Max(baseCardH, Math.Min(CardTallMaxDp, Round(Math.Min(CardMaxDp, width) * CardAspect)));
            int backdrop = usable - s.Message - s.Actions - (height + 12) - party;
            if (backdrop < BackdropLargeMinDp) height = Math.Max(baseCardH, height - (BackdropLargeMinDp - backdrop));
            backdrop = usable - s.Message - s.Actions - (height + 12) - party;
            if (backdrop >= BackdropLargeMinDp)
                return new(new(s.Message, backdrop, s.Actions, height + 12, party), column, width, height, true);
        }
        if (s.Backdrop >= BackdropShortMinDp)
            return new(s, column, Legacy(column, CardDefaultMaxDp), baseCardH, false);
        int shortH = Math.Max(CardMinDp, Math.Min(baseCardH, usable - s.Message - s.Actions - s.Party - BackdropShortMinDp - 12));
        int rest = Math.Max(0, usable - s.Message - s.Actions - (shortH + 12) - s.Party);
        return new(new(s.Message, rest, s.Actions, shortH + 12, s.Party), column, Legacy(column, CardDefaultMaxDp), shortH, false);
    }

    static int Legacy(int column, int width) => column > MaxColumnDp ? (MaxColumnDp - 3 * CardGapDp) / 4 : width;
}
