using System.Text.Json;
using Microsoft.Xna.Framework;
using Runeraid.V1;

namespace RuneRaid;

// Sprites are cropped cells from a common square canvas. Keep the crop's original
// offset so the actor's feet stay still when the wind-up changes sheets.
internal sealed class MonsterAnimation
{
    sealed record Clip(string Sheet, int Columns, int[] Crop, int Ability, string? Mode,
        int Start, int Hit, int LoopFrom, int FrameCount, int Fps, int[]? Beats, int[][]? Frames);
    sealed record Sheet(int Monster, int Canvas, Clip Idle, Clip[] Clips);
    readonly Sheet sheet;
    Clip? move;
    long receivedAt, landsAt;
    bool winding, frozen;
    uint left, windup;

    public MonsterAnimation(string file) =>
        sheet = JsonSerializer.Deserialize<Sheet>(File.ReadAllText(file), JsonSerializerOptions.Web)!;
    public int Monster => sheet.Monster;
    public void Observe(MonsterState? state, long now)
    {
        if (state == null) { move = null; winding = false; return; }
        var active = Array.Find(sheet.Clips, c => c.Ability == state.Ability);
        if (active != null)
        {
            move = active; winding = true; left = state.AbilityMs; windup = state.AbilityWindupMs;
            frozen = state.Frozen; receivedAt = now; landsAt = now + left;
        }
        else if (winding)
        {
            if ((frozen || state.Frozen ? left : landsAt - now) > 300) move = null;
            winding = false;
        }
    }

    static int WindupFrame(Clip clip, long elapsed, long duration)
    {
        if (clip.Mode == "loop")
        {
            int cell = clip.Start + (int)(elapsed * clip.Fps / 1000);
            return cell <= clip.Hit ? cell : clip.LoopFrom + (cell - clip.LoopFrom) % (clip.Hit - clip.LoopFrom + 1);
        }
        if (elapsed >= duration) return clip.Hit;
        var beats = clip.Beats;
        if (beats is { Length: > 1 })
        {
            int beat = Math.Min(beats.Length - 1, (int)(elapsed * beats.Length / duration));
            long start = duration * beat / beats.Length, end = duration * (beat + 1) / beats.Length;
            int next = beat + 1 < beats.Length ? beats[beat + 1] : clip.Hit;
            return beats[beat] + (int)((elapsed - start) * (next - beats[beat]) / Math.Max(1, end - start));
        }
        return clip.Start + (int)(elapsed * (clip.Hit - clip.Start) / duration);
    }

    public (string Sheet, Rectangle Source, Rectangle Destination) Frame(Rectangle box, long now, bool reduced)
    {
        int cell = -1;
        var clip = move;
        if (clip != null && !reduced)
        {
            if (winding)
            {
                long remaining = Math.Max(0, left - (frozen ? 0 : now - receivedAt));
                cell = WindupFrame(clip, Math.Clamp(windup - remaining, 0, windup), windup);
            }
            else
            {
                cell = clip.Hit + (int)(Math.Max(0, now - landsAt) * clip.Fps / 1000);
                if (cell >= clip.FrameCount) { move = null; cell = -1; }
            }
        }
        if (cell < 0)
        {
            clip = sheet.Idle;
            var frames = clip.Frames!;
            long time = reduced ? 0 : now % frames.Sum(f => f[1]);
            foreach (var frame in frames) { cell = frame[0]; if (time < frame[1]) break; time -= frame[1]; }
        }
        var c = clip!.Crop;
        int side = Math.Min(box.Width, box.Height);
        float scale = (float)side / sheet.Canvas;
        return (Path.GetFileNameWithoutExtension(clip.Sheet), new(cell % clip.Columns * c[2], cell / clip.Columns * c[3], c[2], c[3]),
            new(box.Center.X - side / 2 + (int)(scale * c[0]), box.Center.Y - side / 2 + (int)(scale * c[1]), (int)(scale * c[2]), (int)(scale * c[3])));
    }
}
