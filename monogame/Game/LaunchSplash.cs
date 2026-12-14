using FontStashSharp;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Microsoft.Xna.Framework.Input;

namespace RuneRaid;

internal sealed partial class DesktopGame
{
    bool splashVisible;
    double splashDismissAt = 2.4;
    Texture2D? splashGradient;

    void DismissSplash() => splashDismissAt = Math.Min(splashDismissAt, clock);

    bool HandleSplashInput(double now, KeyboardState keys, MouseState next, GamePadState nextPad)
    {
        if (!splashVisible) return false;
        if (next.LeftButton == ButtonState.Pressed && mouse.LeftButton == ButtonState.Released ||
            keys.GetPressedKeys().Any(keyboard.IsKeyUp) ||
            nextPad.IsButtonDown(Buttons.A) && pad.IsButtonUp(Buttons.A) ||
            nextPad.IsButtonDown(Buttons.B) && pad.IsButtonUp(Buttons.B))
            splashDismissAt = Math.Min(splashDismissAt, now);
        while (accessible != null && accessible.Actions.TryDequeue(out var action))
            if (action.Click) splashDismissAt = Math.Min(splashDismissAt, now);
        // Consume input through the last frame of the fade, including a held mouse or key.
        mouse = next; keyboard = keys; pad = nextPad;
        if (now >= splashDismissAt + .4)
        {
            splashVisible = false;
            buttons.Clear();
            focus = -1;
        }
        return true;
    }

    Texture2D SplashBackground()
    {
        if (splashGradient != null) return splashGradient;
        const int side = 256;
        var colors = new Color[side * side];
        Color center = new(0x14, 0x21, 0x3D), middle = new(0x07, 0x0B, 0x14);
        for (int y = 0; y < side; y++)
            for (int x = 0; x < side; x++)
            {
                float radius = new Vector2((2f * x + 1) / side - 1, (2f * y + 1) / side - 1).Length();
                colors[y * side + x] = radius <= .55f ? Color.Lerp(center, middle, radius / .55f)
                    : Color.Lerp(middle, Color.Black, Math.Min(1, (radius - .55f) / .45f));
            }
        splashGradient = new(GraphicsDevice, side, side);
        splashGradient.SetData(colors);
        return splashGradient;
    }

    void DrawSplash()
    {
        float fade = (float)Math.Clamp((clock - splashDismissAt) / .4, 0, 1);
        float opacity = 1 - fade * fade;
        float fadeIn = (float)Math.Clamp(clock / .4, 0, 1);
        float artOpacity = opacity * (1 - (1 - fadeIn) * (1 - fadeIn));
        var bounds = new Rectangle(0, 0, menuWidth, menuHeight);
        buttons.Clear(); labels.Clear(); targets.Clear();
        int side = (int)Math.Ceiling(1.5 * Math.Max(menuWidth, menuHeight));
        batch.Draw(SplashBackground(), new Rectangle((menuWidth - side) / 2, (int)(menuHeight * .45f) - side / 2, side, side), Color.White * opacity);

        bool large = Math.Min(menuWidth, menuHeight) >= 600;
        float fit = Math.Min(1f, (menuHeight - 40) / 405f);
        int gap = (int)((large ? 22 : 26) * fit), trim = (int)(gap * .6f);
        var word = Texture("wordmark-stacked")!;
        var emblem = Texture("emblem")!;
        var ditto = Texture("ditto-white")!;
        Rectangle Logo(Texture2D texture, int width)
        {
            int w = Math.Max(1, (int)(width * fit));
            return new((menuWidth - w) / 2, 0, w, Math.Max(1, w * texture.Height / texture.Width));
        }
        var title = Logo(word, large ? 230 : 190);
        var shield = Logo(emblem, large ? 250 : 230);
        var credit = Logo(ditto, large ? 120 : 100);
        var font = fonts.GetFont(FontSizes.Snap((large ? 17 : 15) * 1.2f * fit));
        var textSize = font.MeasureString("Powered by");
        int total = title.Height + shield.Height - 2 * trim + gap + (int)textSize.Y + (int)(gap * .35f) + credit.Height;
        title.Y = (menuHeight - total) / 2;
        shield.Y = title.Bottom - trim;
        int textY = shield.Bottom - trim + gap;
        credit.Y = textY + (int)textSize.Y + (int)(gap * .35f);
        Color tint = Color.White * artOpacity;
        batch.Draw(word, title, tint);
        batch.Draw(emblem, shield, tint);
        batch.DrawString(font, "Powered by", new((menuWidth - textSize.X) / 2, textY), new Color(201, 206, 214) * artOpacity);
        batch.Draw(ditto, credit, tint);
        var hint = fonts.GetFont(13);
        batch.DrawString(hint, "tap to skip", new((menuWidth - hint.MeasureString("tap to skip").X) / 2, menuHeight - 28), new Color(85, 92, 104) * artOpacity);
        buttons.Add((bounds, DismissSplash, "Kinbrava Mesh, powered by Ditto. Skip intro"));
    }
}
