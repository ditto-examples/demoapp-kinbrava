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

    [LibraryImport("SDL2")] private static partial void SDL_GetVersion(byte* version);
    [LibraryImport("SDL2")] private static partial int SDL_GetWindowWMInfo(nint window, byte* info);
    [LibraryImport("user32.dll")] private static partial int SetProcessDpiAwarenessContext(nint context);
    [LibraryImport("user32.dll")] private static partial uint GetDpiForWindow(nint hwnd);
}
