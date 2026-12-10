using System.Collections.Concurrent;
using DittoSDK;
using DittoSDK.DataStreams;
using Google.Protobuf;
using Runeraid.V1;

namespace RuneRaid;

internal sealed class BoothStreams : IDisposable
{
    internal sealed record Packet(string Peer, string Topic, DittoDataStream Stream, Envelope Message);
    readonly ConcurrentQueue<Packet> packets = new();
    sealed class Link(DittoDataStream stream)
    {
        public DittoDataStream Stream { get; } = stream;
        public uint Sequence;
    }
    readonly Dictionary<(string Peer, string Topic), Link> streams = [];
    long nextCleanup;
    readonly object gate = new();
    readonly List<DittoDataStreamAcceptor> listeners = [];
    bool closed;

    public BoothStreams(Ditto ditto)
    {
        try { listeners.Add(Bind(ditto, "rr_ctrl", DittoDataStreamReliability.Reliable)); listeners.Add(Bind(ditto, "rr_live", DittoDataStreamReliability.Unreliable)); }
        catch { Dispose(); throw; }
    }

    public bool Connected(string peer, string topic)
    {
        lock (gate) return streams.TryGetValue((peer, topic), out var link) && link.Stream.CurrentStatus == DittoDataStreamStatus.Open;
    }

    public IEnumerable<Packet> Drain()
    {
        while (packets.TryDequeue(out var p))
        {
            lock (gate) if (streams.GetValueOrDefault((p.Peer, p.Topic))?.Stream != p.Stream) continue;
            yield return p;
        }
        // Let the consumer process already queued packets before retiring a closed link.
        long now = Environment.TickCount64;
        if (now < nextCleanup) yield break;
        nextCleanup = now + 1000;
        Link[] retired;
        lock (gate)
        {
            var ended = streams.Where(pair => pair.Value.Stream.CurrentStatus != DittoDataStreamStatus.Open).ToArray();
            foreach (var pair in ended) streams.Remove(pair.Key);
            retired = Array.ConvertAll(ended, pair => pair.Value);
        }
        foreach (var link in retired) link.Stream.Dispose();
    }

    public void Dispose()
    {
        lock (gate) closed = true;
        foreach (var listener in listeners) listener.Dispose();
        Link[] remaining;
        lock (gate) { remaining = streams.Values.ToArray(); streams.Clear(); }
        foreach (var link in remaining) link.Stream.Dispose();
    }
    DittoDataStreamAcceptor Bind(Ditto ditto, string topic, DittoDataStreamReliability reliability) =>
        ditto.DataStreams.BindTopic(topic, reliability, candidate =>
        {
            var peer = candidate.PeerKey;
            Link? previous;
            lock (gate)
            {
                if (closed) return;
                DittoDataStream? stream = null;
                stream = candidate.Open(inbound =>
                {
                    Envelope e;
                    try { e = Envelope.Parser.ParseFrom(inbound.Payload); } catch (InvalidProtocolBufferException) { return; }
                    lock (gate) if (stream != null && !closed)
                        packets.Enqueue(new(peer, topic, stream, e));
                });
                streams.Remove((peer, topic), out previous);
                streams[(peer, topic)] = new Link(stream);
            }
            previous?.Stream.Dispose();
        });

    public void Transmit(string peer, string topic, Envelope e)
    {
        lock (gate)
        {
            var key = (peer, topic);
            if (!streams.TryGetValue(key, out var link) || link.Stream.CurrentStatus != DittoDataStreamStatus.Open) return;
            var copy = e.Clone();
            copy.Seq = unchecked(++link.Sequence);
            var bytes = copy.ToByteArray();
            DesktopMesh.Send(link.Stream, bytes);
        }
    }

}
