using System.Net;
using System.Net.Sockets;
using DittoSDK;
using DittoSDK.DataStreams;
using DittoSDK.Transport;
using Google.Protobuf;
using Runeraid.V1;

namespace RuneRaid;

internal static class StreamCheck
{
    // Exercise the native endpoint over actual loopback TCP with two isolated stores.
    public static async Task Run()
    {
        var folder = Directory.CreateTempSubdirectory("kinbrava-stream-check-");
        try { await Exchange(folder.FullName); }
        finally { folder.Delete(true); }
    }

    static async Task Exchange(string folder)
    {
        using var host = MeshSession.Open(Path.Combine(folder, "host"));
        using var client = MeshSession.Open(Path.Combine(folder, "player"));
        using var listener = new TcpListener(IPAddress.Loopback, 0);
        listener.Start();
        var port = ((IPEndPoint)listener.LocalEndpoint).Port;
        listener.Stop();
        var accept = new DittoTransportConfigBuilder();
        accept.Listen.Tcp.Enabled = true; accept.Listen.Tcp.InterfaceIp = "127.0.0.1"; accept.Listen.Tcp.Port = checked((ushort)port);
        host.TransportConfig = accept.Build();
        var dial = new DittoTransportConfig();
        dial.Connect.TcpServers.Add($"127.0.0.1:{port}");
        client.TransportConfig = dial;
        host.Sync.Start(); client.Sync.Start();
        using var deadline = new CancellationTokenSource(TimeSpan.FromSeconds(45));
        foreach (var topic in new[] { "rr_ctrl", "rr_live" })
        {
            var reliability = topic == "rr_ctrl" ? DittoDataStreamReliability.Reliable : DittoDataStreamReliability.Unreliable;
            var incoming = new TaskCompletionSource<DittoDataStream>(TaskCreationOptions.RunContinuationsAsynchronously);
            var ping = new TaskCompletionSource<Envelope>(TaskCreationOptions.RunContinuationsAsynchronously);
            var pong = new TaskCompletionSource<Envelope>(TaskCreationOptions.RunContinuationsAsynchronously);
            using var acceptor = host.DataStreams.BindTopic(topic, reliability, c =>
                incoming.TrySetResult(c.Open(msg => ping.TrySetResult(Envelope.Parser.ParseFrom(msg.Payload)))));
            var key = host.Presence.Graph.LocalPeer.PeerKey;
            while (!client.Presence.Graph.RemotePeers.Any(p => p.PeerKey == key)) await Task.Delay(100, deadline.Token);
            using var candidate = await client.DataStreams.ConnectAsync(key, topic, new() { Reliability = reliability, Timeout = TimeSpan.FromSeconds(8) }, deadline.Token);
            using var player = candidate.Open(msg => pong.TrySetResult(Envelope.Parser.ParseFrom(msg.Payload)));
            using var server = await incoming.Task.WaitAsync(deadline.Token);
            player.SendAndForget(new Envelope { Ping = new() { ClientTimeMs = 314 } }.ToByteArray());
            var request = await ping.Task.WaitAsync(deadline.Token);
            server.SendAndForget(new Envelope { Pong = new() { ClientTimeMs = request.Ping.ClientTimeMs } }.ToByteArray());
            if ((await pong.Task.WaitAsync(deadline.Token)).Pong.ClientTimeMs != 314) throw new InvalidDataException(topic);
            Console.WriteLine($"{topic} {reliability} protobuf round trip passed");
        }
    }
}
