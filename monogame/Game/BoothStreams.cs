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
    readonly Dictionary<(string, string), DittoDataStream> streams = [];
    readonly Dictionary<(string, string), uint> sequences = [];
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
        lock (gate) return streams.TryGetValue((peer, topic), out var link) && link.CurrentStatus == DittoDataStreamStatus.Open;
    }

    public IEnumerable<Packet> Drain()
    {
        while (packets.TryDequeue(out var p))
        {
            lock (gate) if (streams.GetValueOrDefault((p.Peer, p.Topic)) != p.Stream) continue;
            yield return p;
        }
    }

    public void Dispose()
    {
        lock (gate) closed = true;
        foreach (var listener in listeners) listener.Dispose();
        lock (gate) { foreach (var stream in streams.Values) stream.Dispose(); streams.Clear(); }
    }
    DittoDataStreamAcceptor Bind(Ditto ditto, string topic, DittoDataStreamReliability reliability) =>
        ditto.DataStreams.BindTopic(topic, reliability, candidate =>
        {
            var peer = candidate.PeerKey;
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
                if (streams.Remove((peer, topic), out var old)) old.Dispose();
                streams[(peer, topic)] = stream;
            }
        });

    public void Transmit(string peer, string topic, Envelope e)
    {
        lock (gate)
        {
            var key = (peer, topic);
            if (!streams.TryGetValue(key, out var link) || link.CurrentStatus != DittoDataStreamStatus.Open) return;
            var copy = e.Clone();
            copy.Seq = sequences[key] = unchecked(sequences.GetValueOrDefault(key) + 1);
            var bytes = copy.ToByteArray();
            DesktopMesh.Send(link, bytes);
        }
    }

}
