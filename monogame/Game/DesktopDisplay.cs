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

    // The SDL2 library MonoGame DesktopGL loaded for its window, by its per-platform file name.
    static nint Sdl2()
    {
        string name = OperatingSystem.IsWindows() ? "SDL2.dll" : OperatingSystem.IsMacOS() ? "libSDL2-2.0.0.dylib" : "libSDL2-2.0.so.0";
        return NativeLibrary.TryLoad(Path.Combine(AppContext.BaseDirectory, name), out var library) ||
            NativeLibrary.TryLoad(name, typeof(DesktopDisplay).Assembly, null, out library) ? library : 0;
    }

    // SDL window sizes are points on macOS and pixels on Windows and Linux: `scale` converts points to pixels there.
    internal static void SetMinimumWindowSize(nint window, int width, int height, float scale = 1)
    {
        if (Sdl2() is not (not 0 and var library) || !NativeLibrary.TryGetExport(library, "SDL_SetWindowMinimumSize", out var set)) return;
        ((delegate* unmanaged<nint, int, int, void>)set)(window, (int)MathF.Ceiling(width * scale), (int)MathF.Ceiling(height * scale));
    }

    internal static (int Width, int Height) MinimumWindowSize(nint window)
    {
        if (Sdl2() is not (not 0 and var library) || !NativeLibrary.TryGetExport(library, "SDL_GetWindowMinimumSize", out var get)) return (0, 0);
        int width, height;
        ((delegate* unmanaged<nint, int*, int*, void>)get)(window, &width, &height);
        return (width, height);
    }

    [LibraryImport("libSDL2-2.0.so.0")] private static partial int SDL_GetWindowDisplayIndex(nint window);
    [LibraryImport("libSDL2-2.0.so.0")] private static partial int SDL_GetDisplayDPI(int display, out float diagonal, out float horizontal, out float vertical);
    [LibraryImport("SDL2")] private static partial void SDL_GetVersion(byte* version);
    [LibraryImport("SDL2")] private static partial int SDL_GetWindowWMInfo(nint window, byte* info);
    [LibraryImport("user32.dll")] private static partial int SetProcessDpiAwarenessContext(nint context);
    [LibraryImport("user32.dll")] private static partial uint GetDpiForWindow(nint hwnd);
}
