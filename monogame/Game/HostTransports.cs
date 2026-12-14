using Runeraid.V1;

namespace RuneRaid;

// The host's table-wide SetTransports (TableClient.swift `transportsSetByHost` / `checkHostReachable`): applied at once,
// and reverted to this player's own setting after RevertAfterMs without the host. Only the worker thread uses it.
internal sealed class HostTransports
{
    internal const long RevertAfterMs = 8_000;
    bool setByHost;
    long? lostSince;

    internal bool SetByHost => setByHost;

    // The Ditto transport mode for the host's choice. ALL clears the override, as on Swift.
    internal string Apply(TransportMode mode)
    {
        setByHost = mode != TransportMode.All;
        lostSince = null;
        return mode switch { TransportMode.Bluetooth => "ble", TransportMode.P2PWifi => "p2p", TransportMode.Wifi => "lan", _ => "all" };
    }

    // True once, when the host has been unreachable for RevertAfterMs while its override holds; the override is then cleared.
    internal bool ShouldRevert(bool hostReachable, long nowMs)
    {
        if (!setByHost || hostReachable) { lostSince = null; return false; }
        lostSince ??= nowMs;
        if (nowMs - lostSince.Value < RevertAfterMs) return false;
        setByHost = false;
        lostSince = null;
        return true;
    }
}
