using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json.Nodes;

namespace RuneRaid;

internal static partial class ClaimCodes
{
    [LibraryImport("rrrules")] private static unsafe partial int rr_claim_draw(byte* random, int size, byte* output);
    [LibraryImport("rrrules")] private static unsafe partial int rr_claim_digest(byte* input, int size, byte* hex);

    internal static unsafe JsonObject Generate()
    {
        byte* random = stackalloc byte[24];
        byte* display = stackalloc byte[17];
        do { RandomNumberGenerator.Fill(new Span<byte>(random, 24)); } while (rr_claim_draw(random, 24, display) == 0);
        string code = Encoding.ASCII.GetString(display, 16);
        return new() { ["code"] = code, ["hash"] = Hash(code) };
    }

    internal static unsafe string Hash(string input)
    {
        byte[] data = Encoding.UTF8.GetBytes(input.ToUpperInvariant());
        byte* hex = stackalloc byte[65];
        fixed (byte* text = data)
            if (rr_claim_digest(text, data.Length, hex) == 0) throw new InvalidOperationException("Enter a valid prize code");
        return Encoding.ASCII.GetString(hex, 64);
    }
}
