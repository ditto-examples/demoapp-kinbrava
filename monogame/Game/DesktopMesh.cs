using System.Text.Json;
using DittoSDK;
using DittoSDK.Transport;

namespace RuneRaid;

internal static class DesktopMesh
{
    internal static void Configure(Ditto ditto, Profile profile, string? connect = null, int listen = 0, bool loopback = false, string? overrideMode = null)
    {
        var mode = overrideMode ?? Environment.GetEnvironmentVariable("RR_TRANSPORTS") ?? profile.Transport;
        var b = new DittoTransportConfigBuilder(ditto.TransportConfig);
        if (mode == "all" && overrideMode != null) b = new DittoTransportConfigBuilder(ditto.TransportConfig.EnableAllPeerToPeer());
        if (mode != "all")
        {
            b.PeerToPeer.Lan.Enabled = mode == "lan";
            b.PeerToPeer.BluetoothLE.Enabled = mode == "ble";
            b.PeerToPeer.Awdl.Enabled = mode == "p2p";
            b.PeerToPeer.WifiAware.Enabled = mode == "p2p";
        }
        if (listen > 0)
        {
            b.Listen.Tcp.Enabled = true;
            b.Listen.Tcp.Port = checked((ushort)listen);
            b.Listen.Tcp.InterfaceIp = loopback ? "127.0.0.1" : "0.0.0.0";
        }
        var config = b.Build();
        if (!string.IsNullOrEmpty(connect)) config.Connect.TcpServers.Add(connect);
        ditto.TransportConfig = config;
    }
    // A remote peer can close a stream between CurrentStatus and the native send.
    internal static void Send(DittoSDK.DataStreams.DittoDataStream link, byte[] bytes)
    {
        try { if (bytes.Length <= link.MaxSendSize) link.SendAndForget(bytes); }
        catch (DittoSDK.Exceptions.DittoException) when (link.CurrentStatus != DittoSDK.DataStreams.DittoDataStreamStatus.Open) { }
        catch (ObjectDisposedException) { }
    }
    internal static void Player(Ditto ditto, Profile p, string place) =>
        ditto.Presence.SetPeerMetadataJsonString(JsonSerializer.Serialize(new { name = p.Name, @class = p.ClassId, portrait = p.Portrait, code = p.DeviceId[..4].ToUpperInvariant(), at = place }));
}
