namespace RuneRaid;

// FontStashSharp keeps a glyph atlas for every distinct size it is asked for and never frees it. Sizes computed from
// window and text widths are snapped to half-point steps first, so the number of sizes stays small.
internal static class FontSizes
{
    internal const float Step = .5f;
    internal static float Snap(float size) => Math.Max(1, MathF.Round(size / Step) * Step);
    // For text shrunk to fit a box: never larger than asked.
    internal static float SnapDown(float size) => Math.Max(1, MathF.Floor(size / Step) * Step);
}
