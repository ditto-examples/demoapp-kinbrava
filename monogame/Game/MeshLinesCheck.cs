using DittoSDK.Transport;

namespace RuneRaid;

/// The mesh graph's line shapes match the Apple (MeshColors.dash) and Cocos (ConnectionStyles.kt)
/// viewers, so a link reads without colour, and parallel links sit side by side.
internal static class MeshLinesCheck
{
    public static void Run()
    {
        Expect(DittoConnectionType.AccessPoint, []);                    // solid
        Expect(DittoConnectionType.Bluetooth, [0, 6]);                  // dotted
        Expect(DittoConnectionType.P2PWiFi, [10, 7]);                   // dashed
        Expect(DittoConnectionType.WebSocket, [12, 6, 0, 6]);           // dash-dot
        Expect(DittoConnectionType.Multicast, [12, 6, 0, 5, 0, 6]);     // dash-dot-dot
        foreach (var type in Enum.GetValues<DittoConnectionType>())
        {
            var dash = MeshLines.Dash(type);
            for (int i = 1; i < dash.Length; i += 2)
                if (dash[i] - MeshLines.Width < 3) throw new InvalidDataException($"{type}: a gap vanishes under the round caps");
        }
        Same(MeshLines.Offset(0, 1), 0);
        Same(MeshLines.Offset(0, 2), 10);
        Same(MeshLines.Offset(1, 2), -10);
        Same(MeshLines.Offset(1, 3), 0);
        Same(MeshLines.Offset(2, 3), -10);
        Console.WriteLine("Mesh line shapes and parallel offsets match the Apple and Cocos viewers.");
    }

    static void Expect(DittoConnectionType type, float[] dash)
    {
        if (!MeshLines.Dash(type).SequenceEqual(dash))
            throw new InvalidDataException($"{type}: dash [{string.Join(", ", MeshLines.Dash(type))}], expected [{string.Join(", ", dash)}]");
    }

    static void Same(float actual, float expected)
    {
        if (MathF.Abs(actual - expected) > .001f) throw new InvalidDataException($"offset {actual}, expected {expected}");
    }
}
