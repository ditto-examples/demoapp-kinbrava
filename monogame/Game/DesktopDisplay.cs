using System.Runtime.InteropServices;

namespace RuneRaid;

internal static unsafe partial class DesktopDisplay
{
    // SDL2 returns the Win32 HWND in the Windows member of SDL_SysWMinfo.
    internal static nint WindowsHandle(nint window)
    {
        byte* info = stackalloc byte[256];
        SDL_GetVersion(info);
        if (SDL_GetWindowWMInfo(window, info) == 0) throw new InvalidOperationException("Could not retrieve game window");
        return *(nint*)(info + 8);
    }

    internal static void EnablePerMonitorDpi() => SetProcessDpiAwarenessContext(-4); // PER_MONITOR_AWARE_V2
    internal static float DpiScale(nint hwnd) => Math.Max(1f, GetDpiForWindow(hwnd) / 96f);

    static int lastDisplay = -1;
    static long nextDpiRead;
    static float linuxScale = 1;

    internal static float LinuxScale(nint window)
    {
        int display = SDL_GetWindowDisplayIndex(window);
        long now = Environment.TickCount64;
        if (display != lastDisplay || now >= nextDpiRead)
        {
            lastDisplay = display;
            nextDpiRead = now + 2000;
            linuxScale = display >= 0 && SDL_GetDisplayDPI(display, out _, out float dpi, out _) == 0 && float.IsFinite(dpi)
                ? Math.Clamp(MathF.Round(dpi / 96f * 4) / 4, 1, 4) : 1;
        }
        return linuxScale;
    }

    [LibraryImport("libSDL2-2.0.so.0")] private static partial int SDL_GetWindowDisplayIndex(nint window);
    [LibraryImport("libSDL2-2.0.so.0")] private static partial int SDL_GetDisplayDPI(int display, out float diagonal, out float horizontal, out float vertical);
    [LibraryImport("SDL2")] private static partial void SDL_GetVersion(byte* version);
    [LibraryImport("SDL2")] private static partial int SDL_GetWindowWMInfo(nint window, byte* info);
    [LibraryImport("user32.dll")] private static partial int SetProcessDpiAwarenessContext(nint context);
    [LibraryImport("user32.dll")] private static partial uint GetDpiForWindow(nint hwnd);
}
