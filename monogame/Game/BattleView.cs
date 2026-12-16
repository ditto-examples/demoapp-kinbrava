using System.Runtime.InteropServices;
using Microsoft.Xna.Framework;
using Runeraid.V1;

namespace RuneRaid;

internal sealed partial class DesktopGame
{
    readonly List<(Rectangle Box, int Slot, bool Hero)> targets = [];
    void CastAt(int index, bool hero)
    {
        if (selected == 0 || (session == null && events == null) || outcome.Length > 0) return;
        var e = new Envelope { Slot = slot };
        if (page is Page.Duel or Page.Arena or Page.Tournament)
            NoteDuelCast(e.TourneyCast = new() { CardId = selected, CastId = ++castId, TargetSlot = (uint)index });
        else
            e.Cast = new()
            {
                CardId = selected,
                CastId = ++castId,
                Target = hero
                ? new Target { HeroSlot = (uint)index } : new Target { MonsterIndex = (uint)index }
            };
        if (events != null) { if (!spectating) events.Send(e); } else session!.Send(e);
        NoteCast(castId, selected);
        selected = 0;
    }

    void Primitive(DuelEffects.Drawable d)
    {
        var color = new Color((int)(d.Rgb >> 16) & 255, (int)(d.Rgb >> 8) & 255, (int)d.Rgb & 255) * Math.Clamp(d.Alpha / 255f, 0, 1);
        if (d.Shape == 2)
        {
            string text = Marshal.PtrToStringUTF8(d.Text) ?? "";
            Label(text, d.X - fonts.GetFont(Math.Max(8, (int)(d.TextSize * d.Scale))).MeasureString(text).X / 2, -d.Y,
                Math.Max(8, (int)(d.TextSize * d.Scale)), color);
            return;
        }
        int radius = Math.Clamp((int)Math.Ceiling(d.Radius), 1, 256);
        int inner = d.Shape == 1 ? Math.Max(0, radius - (int)Math.Ceiling(d.Thickness)) : 0;
        for (int y = -radius; y <= radius; y++)
        {
            int x = (int)Math.Sqrt(radius * radius - y * y);
            int hole = Math.Abs(y) < inner ? (int)Math.Sqrt(inner * inner - y * y) : 0;
            int cy = (int)-d.Y + y, cx = (int)d.X;
            if (hole == 0) Fill(new(cx - x, cy, 2 * x + 1, 1), color);
            else { Fill(new(cx - x, cy, x - hole + 1, 1), color); Fill(new(cx + hole, cy, x - hole + 1, 1), color); }
        }
    }
}
