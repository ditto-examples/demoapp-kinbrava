using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json.Nodes;

namespace RuneRaid;

internal static partial class ClaimCodes
{
    [LibraryImport("rrrules")] private static unsafe partial int rr_claim_draw(byte* random, int size, byte* output);
    [LibraryImport("rrrules")] private static unsafe partial int rr_claim_body(byte* clean, int size, byte* output);
    [LibraryImport("rrrules")] private static partial nint rr_claim_salt();
    [LibraryImport("rrrules")] private static partial int rr_claim_rounds();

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
        const string separators = "-‐‑‒–—_.·";
        string cleaned = string.Concat(input.ToUpperInvariant().Where(c => !char.IsWhiteSpace(c) && !separators.Contains(c)));
        byte[] data = Encoding.UTF8.GetBytes(cleaned);
        byte* body = stackalloc byte[12];
        fixed (byte* p = data)
            if (rr_claim_body(p, data.Length, body) == 0) throw new InvalidOperationException("Enter a valid prize code");
        string salt = Marshal.PtrToStringUTF8(rr_claim_salt())!;
        Span<byte> digest = stackalloc byte[SHA256.HashSizeInBytes];
        Span<byte> next = stackalloc byte[SHA256.HashSizeInBytes];
        SHA256.HashData(Encoding.UTF8.GetBytes(salt + Encoding.ASCII.GetString(body, 11)), digest);
        int rounds = rr_claim_rounds();
        for (int round = 1; round < rounds; round++)
        {
            SHA256.HashData(digest, next);
            next.CopyTo(digest);
        }
        return Convert.ToHexStringLower(digest);
    }
}
