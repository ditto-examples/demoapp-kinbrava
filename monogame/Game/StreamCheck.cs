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
        var hostKey = host.Presence.Graph.LocalPeer.PeerKey;
        while (!client.Presence.Graph.RemotePeers.Any(p => p.PeerKey == hostKey))
            await Task.Delay(100, deadline.Token);

        using var booth = new BoothStreams(host);
        await CheckBufferedOpen(booth, host, client, hostKey, deadline.Token);
        foreach (var topic in new[] { "rr_ctrl", "rr_live" })
        {
            var reliability = topic == "rr_ctrl" ? DittoDataStreamReliability.Reliable : DittoDataStreamReliability.Unreliable;
            var options = new DittoDataStreamConnectOptions { Reliability = reliability, Timeout = TimeSpan.FromSeconds(8) };
            for (uint attempt = 1; attempt <= 2; attempt++)
            {
                var response = new TaskCompletionSource<Envelope>(TaskCreationOptions.RunContinuationsAsynchronously);
                using var candidate = await client.DataStreams.ConnectAsync(hostKey, topic, options, deadline.Token);
                using var player = candidate.Open(msg => response.TrySetResult(Envelope.Parser.ParseFrom(msg.Payload)));
                player.SendAndForget(new Envelope { Ping = new() { ClientTimeMs = attempt } }.ToByteArray());
                BoothStreams.Packet? request = null;
                while (request == null)
                {
                    request = booth.Drain().FirstOrDefault();
                    if (request == null) await Task.Delay(20, deadline.Token);
                }
                if (request.Topic != topic || request.Message.Ping?.ClientTimeMs != attempt)
                    throw new InvalidDataException("Wrong stream request");
                booth.Transmit(request.Peer, topic, new() { Pong = new() { ClientTimeMs = attempt } });
                var reply = await response.Task.WaitAsync(deadline.Token);
                if (reply.Seq != 1 || reply.Pong?.ClientTimeMs != attempt)
                    throw new InvalidDataException("Wrong response or stale stream sequence");

                await player.CloseAsync(deadline.Token);
                while (true)
                {
                    foreach (var unused in booth.Drain()) { }
                    try { _ = request.Stream.CurrentStatus; }
                    catch (ObjectDisposedException) { break; }
                    await Task.Delay(50, deadline.Token);
                }
            }
            Console.WriteLine($"{topic} {reliability} protobuf round trips, native stream cleanup and reconnect passed");
        }
    }

    static async Task CheckBufferedOpen(BoothStreams booth, Ditto host, Ditto client, string hostKey, CancellationToken token)
    {
        const string topic = "rr_buf";
        using var acceptor = host.DataStreams.BindTopic(topic, DittoDataStreamReliability.Reliable, candidate =>
            booth.Accept(candidate.PeerKey, topic, receive =>
            {
                // Exercise the SDK's synchronous drain order deterministically on an actual stream.
                receive(new Envelope { TourneyHello = new() { ProtocolVersion = 13 } }.ToByteArray());
                receive(new Envelope { TourneyReady = new() { MatchId = "r1m0" } }.ToByteArray());
                return candidate.Open(inbound => receive(inbound.Payload));
            }));
        var options = new DittoDataStreamConnectOptions { Reliability = DittoDataStreamReliability.Reliable };
        using var candidate = await client.DataStreams.ConnectAsync(hostKey, topic, options, token);
        using var player = candidate.Open(_ => { });
        player.SendAndForget(new Envelope { Ping = new() { ClientTimeMs = 42 } }.ToByteArray());
        var received = new List<BoothStreams.Packet>();
        while (received.All(packet => packet.Message.Ping == null))
        {
            received.AddRange(booth.Drain());
            if (received.All(packet => packet.Message.Ping == null)) await Task.Delay(20, token);
        }
        if (received.Count != 3 || received[0].Message.TourneyHello?.ProtocolVersion != 13 ||
            received[1].Message.TourneyReady?.MatchId != "r1m0" || received[2].Message.Ping?.ClientTimeMs != 42 ||
            received.Any(packet => packet.Topic != topic || packet.Stream != received[0].Stream))
            throw new InvalidDataException("Buffered opening messages did not arrive once, in order, on the accepted stream");
        Console.WriteLine("Buffered HELLO and READY arrived before the subsequent live message on the same stream");
    }
}
