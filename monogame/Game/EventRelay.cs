using DittoSDK;
using System.Text.Json.Nodes;

namespace RuneRaid;

internal sealed class EventRelay : IDisposable
{
    static readonly string[] collections = ["runs", "arenaResults", "claims", "tournaments", "tournamentEntries"];
    readonly List<IDisposable> subscriptions = [];

    public EventRelay(Ditto ditto, params string[] alreadySubscribed)
    {
        try
        {
            foreach (var name in collections.Except(alreadySubscribed))
                subscriptions.Add(ditto.Sync.RegisterSubscription($"SELECT * FROM {name}", new Dictionary<string, object>()));
        }
        catch { Dispose(); throw; }
    }

    public static async Task WithdrawEntries(Profile profile)
    {
        if (!MeshSession.HasConfiguration) return;
        using var ditto = MeshSession.Open(Path.Combine(Profile.Folder, "mesh"));
        var rules = EventRpc.Shared;
        var request = new JsonObject { ["action"] = "withdrawAll", ["player"] = EventSession.PlayerId(profile) };
        foreach (var (collection, field) in new[] { ("tournaments", "tournaments"), ("tournamentEntries", "entries") })
        {
            using var rows = await ditto.Store.ExecuteAsync($"SELECT * FROM {collection}");
            request[field] = new JsonArray(rows.Items.Select(r => JsonNode.Parse(r.JsonString())).ToArray());
        }
        var withdrawals = await rules.Call(request, CancellationToken.None);
        foreach (var entry in withdrawals.AsArray())
        {
            using var saved = await ditto.Store.ExecuteAsync("INSERT INTO tournamentEntries DOCUMENTS (:doc) ON ID CONFLICT DO UPDATE",
                new() { ["doc"] = Documents.Value(entry)! });
        }
    }

    public void Dispose()
    {
        foreach (var subscription in subscriptions) subscription.Dispose();
        subscriptions.Clear();
    }
}

// A configured desktop still relays tournament and score documents from its home
// screen and during local practice, just as a phone at the booth does.
internal sealed class MenuMesh : IDisposable, IAsyncDisposable
{
    readonly CancellationTokenSource stop = new();
    readonly Task worker;
    public volatile Radios AvailableRadios = Radios.All;
    public volatile bool Ready;
    public volatile string Error = "";
    public MenuMesh(Profile profile, string? storage = null, string? connect = null)
    {
        var hero = new RegistrationHero(profile);
        worker = Task.Run(async () =>
        {
            try
            {
                using var ditto = MeshSession.Open(storage ?? Path.Combine(Profile.Folder, "mesh"));
                using var relay = new EventRelay(ditto);
                var defaults = ditto.TransportConfig.PeerToPeer;
                AvailableRadios = (defaults.Lan.Enabled ? Radios.Wifi : 0) |
                    (defaults.Awdl.Enabled || defaults.WifiAware.Enabled ? Radios.PeerWifi : 0) |
                    (defaults.BluetoothLE.Enabled ? Radios.Bluetooth : 0);
                DesktopMesh.Configure(ditto, profile, connect ?? Environment.GetEnvironmentVariable("RR_TCP_CONNECT"));
                DesktopMesh.Player(ditto, profile, "menu");
                ditto.Sync.Start();
                Ready = true;
                while (!stop.IsCancellationRequested)
                {
                    await ArenaOutbox.Publish(profile, ditto);
                    await hero.FollowFromMenu(ditto, EventRpc.Shared, stop.Token);
                    await Task.Delay(5000, stop.Token);
                }
            }
            catch (OperationCanceledException) when (stop.IsCancellationRequested) { }
            catch (Exception error) { Ready = false; Error = error.Message; Console.Error.WriteLine($"Menu mesh: {error.Message}"); }
        });
    }
    public void Dispose() => DisposeAsync().AsTask().GetAwaiter().GetResult();
    public ValueTask DisposeAsync() => SessionShutdown.StopAsync(stop, worker);
}
