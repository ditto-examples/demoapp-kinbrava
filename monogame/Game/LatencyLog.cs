using System.Globalization;
using DittoSDK.Transport;

namespace RuneRaid;

internal sealed class LatencyLog(string role) : IDisposable
{
    StreamWriter? file;
    bool unavailable;
    readonly object gate = new();
    public void Record(DittoPresenceGraph graph, string peer, int elapsed)
    {
        if (elapsed < 0 || elapsed > 60_000) return;
        lock (gate)
        {
            if (unavailable) return;
            try
            {
                static string Cell(string? value) => (value ?? "").Replace(',', ' ').Replace('\n', ' ').Replace('\r', ' ');
                var local = Cell(graph.LocalPeer.DeviceName);
                if (file == null)
                {
                    var folder = Path.Combine(Profile.Folder, "latency"); Directory.CreateDirectory(folder);
                    file = File.CreateText(Path.Combine(folder, $"rtt-{role}-{DateTime.UtcNow:yyyyMMdd-HHmmss}-{Guid.NewGuid():N}.csv"));
                    file.AutoFlush = true;
                    file.WriteLine("wall_time_ms,role,local_device,peer_key,peer_device,rtt_ms,transports");
                }
                var remote = graph.RemotePeers.FirstOrDefault(p => p.PeerKey == peer);
                var route = string.Join("+", graph.LocalPeer.Connections.Where(c => c.PeerKey1 == peer || c.PeerKey2 == peer).Select(c => c.ConnectionType.ToString()).Distinct());
                file.WriteLine(string.Join(",", DateTimeOffset.UtcNow.ToUnixTimeMilliseconds().ToString(CultureInfo.InvariantCulture), role, local, Cell(peer), Cell(remote.DeviceName), elapsed, route == "" ? "routed" : route));
            }
            catch (IOException) { unavailable = true; }
            catch (UnauthorizedAccessException) { unavailable = true; }
        }
    }
    public void Dispose() { lock (gate) { unavailable = true; file?.Dispose(); } }
}
