using System.Runtime.InteropServices;

namespace RuneRaid;

internal static partial class DesktopPower
{
    [StructLayout(LayoutKind.Sequential)]
    struct PowerStatus
    {
        public byte Ac, Battery, Percent, Saver;
        public uint Remaining, Full;
    }
    [LibraryImport("kernel32.dll")]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static partial bool GetSystemPowerStatus(out PowerStatus status);
    [LibraryImport("user32.dll", EntryPoint = "SystemParametersInfoW")]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static partial bool GetSystemPreference(uint setting, uint param, out int value, uint flags);

    public static bool ReduceMotion() =>
        OperatingSystem.IsMacOS() ? MacDesktop.ReduceMotion : OperatingSystem.IsWindows() && GetSystemPreference(0x1042, 0, out int animations, 0) && animations == 0;

    public static bool Saving()
    {
        if (OperatingSystem.IsMacOS()) return MacDesktop.LowPower;
        if (OperatingSystem.IsWindows()) return GetSystemPowerStatus(out var power) && power.Saver == 1;
        const string profile = "/sys/firmware/acpi/platform_profile";
        if (!OperatingSystem.IsLinux() || !File.Exists(profile)) return false;
        try { return File.ReadAllText(profile).Trim() == "low-power"; }
        catch (IOException) { return false; }
        catch (UnauthorizedAccessException) { return false; }
    }
}
