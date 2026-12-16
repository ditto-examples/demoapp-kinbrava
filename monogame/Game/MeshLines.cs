using DittoSDK.Transport;
using Microsoft.Xna.Framework;

namespace RuneRaid;

/// How the mesh graph draws a link, the same as the Apple viewer's MeshLine and the Cocos MeshPage:
/// a quadratic curve 2 wide with round caps, a dash pattern per transport so every type has its own
/// shape (colour is never the only cue), and parallel transports shifted sideways.
internal static class MeshLines
{
    public const float Width = 2;

    /// On and off lengths; a 0 is a round dot, the caps eat <see cref="Width"/> of every gap, an
    /// empty pattern is solid. Same values as RRNet MeshColors.dash and Kotlin ConnectionStyles.kt.
    public static float[] Dash(DittoConnectionType type) => type switch
    {
        DittoConnectionType.AccessPoint => [],                    // solid
        DittoConnectionType.Bluetooth => [0, 6],                  // dotted
        DittoConnectionType.P2PWiFi => [10, 7],                   // dashed
        DittoConnectionType.WebSocket => [12, 6, 0, 6],           // dash-dot
        DittoConnectionType.Multicast => [12, 6, 0, 5, 0, 6],     // dash-dot-dot
        _ => [4, 6],                                              // short dash
    };

    public static string Shape(DittoConnectionType type) => type switch
    {
        DittoConnectionType.AccessPoint => "solid",
        DittoConnectionType.Bluetooth => "dotted",
        DittoConnectionType.P2PWiFi => "dashed",
        DittoConnectionType.WebSocket => "dash-dot",
        DittoConnectionType.Multicast => "dash-dot-dot",
        _ => "short dash",
    };

    /// Sideways shift of both ends of the i-th of n links between one pair (Swift updateLines).
    public static float Offset(int i, int count) => count switch
    {
        2 => i == 0 ? 10 : -10,
        > 2 => 10 - 20f / (count - 1) * i,
        _ => 0,
    };

    /// The link's curve: bowed to one side, or outward from `center` when `outward` (a link between
    /// two peers that aren't this device), as in the Apple MeshLine.
    public static List<Vector2> Curve(Vector2 a, Vector2 b, float offset, bool outward, Vector2 center, float zoom)
    {
        float distance = Vector2.Distance(a, b);
        if (distance < .1f) return [a];
        var side = new Vector2(-(b - a).Y, (b - a).X) / distance;
        a += side * offset;
        b += side * offset;
        var mid = (a + b) / 2;
        var fromCenter = mid - center;
        var control = mid + side * MathF.Min(60 * zoom, distance * .15f);
        if (outward && fromCenter.Length() > 1)
            control = mid + Vector2.Normalize(fromCenter) * MathF.Min(90 * zoom, distance * .25f);
        int steps = Math.Clamp((int)(distance / 6), 16, 96);
        var points = new List<Vector2>(steps + 1);
        for (int i = 0; i <= steps; i++)
        {
            float t = (float)i / steps;
            points.Add(a * ((1 - t) * (1 - t)) + control * (2 * (1 - t) * t) + b * (t * t));
        }
        return points;
    }

    /// The drawn pieces of a dashed polyline, the pattern carried across points (scaled by `zoom`).
    public static List<List<Vector2>> Runs(IReadOnlyList<Vector2> points, float[] pattern, float zoom)
    {
        if (points.Count < 2 || pattern.Length == 0) return [points.ToList()];
        var runs = new List<List<Vector2>>();
        int index = 0;
        float remaining = pattern[0] * zoom;
        var run = new List<Vector2> { points[0] };
        for (int i = 1; i < points.Count; i++)
        {
            Vector2 a = points[i - 1], b = points[i];
            float length = Vector2.Distance(a, b), travelled = 0;
            while (length > 1e-4f && travelled < length)
            {
                float step = MathF.Min(remaining, length - travelled);
                travelled += step;
                remaining -= step;
                var at = a + (b - a) * (travelled / length);
                if (index % 2 == 0) run.Add(at);
                if (remaining < 1e-3f)
                {
                    if (index % 2 == 0) runs.Add(run);
                    index = (index + 1) % pattern.Length;
                    remaining = MathF.Max(1e-3f, pattern[index] * zoom);
                    run = [at];
                }
            }
        }
        if (index % 2 == 0 && run.Count > 1) runs.Add(run);
        return runs;
    }
}
