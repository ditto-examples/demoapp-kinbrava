using StbTrueTypeSharp;

namespace RuneRaid;

// Pixelify Sans covers Latin text only. SwiftUI falls back to the system fonts for anything else (arrows, symbols,
// names in other scripts), so the desktop adds the platform's broad-coverage fonts behind it, in this order.
internal static class FontFallback
{
    static readonly string[] candidates = OperatingSystem.IsMacOS()
        ? ["/System/Library/Fonts/Apple Symbols.ttf", "/System/Library/Fonts/Supplemental/Arial Unicode.ttf", "/Library/Fonts/Arial Unicode.ttf"]
        : OperatingSystem.IsWindows()
            ? [Windows("seguisym.ttf"), Windows("segoeui.ttf"), Windows("arialuni.ttf")]
            : ["/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf", "/usr/share/fonts/TTF/DejaVuSans.ttf",
               "/usr/share/fonts/dejavu/DejaVuSans.ttf", "/usr/share/fonts/truetype/noto/NotoSans-Regular.ttf",
               "/usr/share/fonts/truetype/droid/DroidSansFallbackFull.ttf", "/usr/share/fonts/truetype/arphic/uming.ttf"];

    static string Windows(string name) => Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.Fonts), name);

    static readonly Lazy<byte[][]> fonts = new(() => candidates.Where(File.Exists).Select(path =>
    {
        try { return File.ReadAllBytes(path); }
        catch (IOException) { return null; }
        catch (UnauthorizedAccessException) { return null; }
    }).OfType<byte[]>().ToArray());

    internal static IReadOnlyList<byte[]> Fonts => fonts.Value;

    // True when one of the fonts has a glyph for the code point (the FontSystem uses the first that has one).
    internal static bool Covers(IEnumerable<byte[]> loaded, int codepoint) => loaded.Any(data =>
    {
        var info = StbTrueType.CreateFont(data, 0);
        return info != null && StbTrueType.stbtt_FindGlyphIndex(info, codepoint) != 0;
    });
}
