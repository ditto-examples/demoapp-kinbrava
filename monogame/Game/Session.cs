using System.Collections.Concurrent;
using System.Diagnostics;
using Google.Protobuf;
using Runeraid.V1;

namespace RuneRaid;

internal abstract class Session : IDisposable
{
    public readonly ConcurrentQueue<Envelope> Messages = new();
    public string Status => Volatile.Read(ref status);
    protected string status = "";
    public abstract void Send(Envelope message);
    public abstract void Dispose();
}

// Reliable delivery can repeat a cast. Each seated player has an independent window.
internal sealed class RecentCastIds
{
    readonly Queue<ulong> ids = new(64);

    public bool Remember(ulong id)
    {
        if (ids.Contains(id)) return false;
        if (ids.Count == 64) ids.Dequeue();
        ids.Enqueue(id);
        return true;
    }

    public void Clear() => ids.Clear();
}

internal sealed class RulesSession : Session
{
    readonly Process process;
    bool disposed;

    public RulesSession(string mode, string[] classes, string? tableConfig = null, string? matchId = null, string? botSeats = null)
    {
        var info = RulesCommand.Create(new[] { mode }.Concat(classes));
        if (matchId != null) info.Environment["RR_MATCH_ID"] = matchId;
        if (botSeats != null) info.Environment["RR_BOT_SEATS"] = botSeats;
        if (tableConfig != null) info.Environment["RR_DESKTOP_TABLE"] = tableConfig;
        process = new Process { StartInfo = info, EnableRaisingEvents = true };
        process.OutputDataReceived += (_, e) =>
        {
            if (e.Data is null) return;
            try { Messages.Enqueue(Envelope.Parser.ParseFrom(Convert.FromBase64String(e.Data))); }
            catch (Exception error) { status = error.Message; }
        };
        process.ErrorDataReceived += (_, e) => { if (e.Data != null) Console.Error.WriteLine(e.Data); };
        process.Exited += (_, _) => status = "Rules engine stopped";
        process.Start();
        process.StandardInput.AutoFlush = true;
        process.BeginOutputReadLine();
        process.BeginErrorReadLine();
    }

    public override void Send(Envelope message)
    {
        if (!disposed && !process.HasExited)
            process.StandardInput.WriteLine(Convert.ToBase64String(message.ToByteArray()));
    }

    public override void Dispose()
    {
        disposed = true;
        process.StandardInput.Close();
        if (!process.WaitForExit(1500)) process.Kill(entireProcessTree: true);
        process.Dispose();
    }
}

internal static class RulesCommand
{
    internal static ProcessStartInfo Create(IEnumerable<string> arguments)
    {
        var home = AppContext.BaseDirectory;
        var bundled = Path.Combine(home, "runtime", "bin", OperatingSystem.IsWindows() ? "java.exe" : "java");
        var info = new ProcessStartInfo(File.Exists(bundled) ? bundled : "java")
        {
            UseShellExecute = false,
            RedirectStandardInput = true,
            RedirectStandardOutput = true,
            RedirectStandardError = true,
            CreateNoWindow = true
        };
        foreach (var arg in new[] { "-cp", Path.Combine(home, "Rules", "*"), "com.ditto.runeraid.desktop.DesktopRulesKt" }.Concat(arguments))
            info.ArgumentList.Add(arg);
        return info;
    }
}
