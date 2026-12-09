using System.Runtime.InteropServices;
using ZXing;
using ZXing.Common;
using ZXing.QrCode;
using ZXing.QrCode.Internal;

namespace RuneRaid;

internal static class PrizeQr
{
    public static BitMatrix Encode(string code) => new QRCodeWriter().encode(code, BarcodeFormat.QR_CODE, 1, 1,
        new Dictionary<EncodeHintType, object> { { EncodeHintType.MARGIN, 4 }, { EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M } });
    internal static string? Decode(byte[] rgb, int width, int height) =>
        new BarcodeReaderGeneric { Options = new() { PossibleFormats = [BarcodeFormat.QR_CODE] } }
            .Decode(rgb, width, height, RGBLuminanceSource.BitmapFormat.RGB24)?.Text;
}

// SDL2 owns the game window. SDL3 is initialized only for its portable camera API.
internal sealed partial class PrizeScanner : IDisposable
{
    const uint CameraSubsystem = 0x10000;
    const uint Rgb24 = 0x17101803;
    [StructLayout(LayoutKind.Sequential)]
    struct Surface { public uint Flags, Format; public int W, H, Pitch; public nint Pixels; }
    [LibraryImport("SDL3")][return: MarshalAs(UnmanagedType.I1)] private static partial bool SDL_InitSubSystem(uint flags);
    [LibraryImport("SDL3")] private static partial void SDL_QuitSubSystem(uint flags);
    [LibraryImport("SDL3")] private static partial nint SDL_GetCameras(out int count);
    [LibraryImport("SDL3")] private static partial void SDL_free(nint address);
    [LibraryImport("SDL3")] private static partial nint SDL_OpenCamera(uint id, nint spec);
    [LibraryImport("SDL3")] private static partial int SDL_GetCameraPermissionState(nint camera);
    [LibraryImport("SDL3")] private static partial nint SDL_AcquireCameraFrame(nint camera, nint timestamp);
    [LibraryImport("SDL3")] private static partial nint SDL_ConvertSurface(nint surface, uint format);
    [LibraryImport("SDL3")] private static partial void SDL_DestroySurface(nint surface);
    [LibraryImport("SDL3")] private static partial void SDL_ReleaseCameraFrame(nint camera, nint frame);
    [LibraryImport("SDL3")] private static partial void SDL_CloseCamera(nint camera);
    [LibraryImport("SDL3")] private static partial void SDL_PumpEvents();
    nint camera;
    public PrizeScanner()
    {
        if (!SDL_InitSubSystem(CameraSubsystem)) throw new InvalidOperationException("Camera could not start");
        try
        {
            var ids = SDL_GetCameras(out int count);
            try { if (ids != 0 && count > 0) camera = SDL_OpenCamera((uint)Marshal.ReadInt32(ids), 0); }
            finally { SDL_free(ids); }
            if (camera == 0) throw new InvalidOperationException("No camera available. Enter the prize code.");
        }
        catch { SDL_QuitSubSystem(CameraSubsystem); throw; }
    }
    public string? Read()
    {
        SDL_PumpEvents();
        if (SDL_GetCameraPermissionState(camera) < 0) throw new InvalidOperationException("Camera permission was denied");
        var frame = SDL_AcquireCameraFrame(camera, 0);
        if (frame == 0) return null;
        try
        {
            var rgb = SDL_ConvertSurface(frame, Rgb24); if (rgb == 0) return null;
            try
            {
                var surface = Marshal.PtrToStructure<Surface>(rgb);
                var bytes = new byte[checked(surface.W * surface.H * 3)];
                int row = surface.W * 3;
                for (int y = 0; y < surface.H; y++) Marshal.Copy(surface.Pixels + y * surface.Pitch, bytes, y * row, row);
                return PrizeQr.Decode(bytes, surface.W, surface.H);
            }
            finally { SDL_DestroySurface(rgb); }
        }
        finally { SDL_ReleaseCameraFrame(camera, frame); }
    }
    public void Dispose() { if (camera == 0) return; SDL_CloseCamera(camera); camera = 0; SDL_QuitSubSystem(CameraSubsystem); }
}
