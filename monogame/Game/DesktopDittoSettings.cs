namespace RuneRaid;

internal sealed record DesktopDittoSettings(string DatabaseId, string ConnectUrl, string DevelopmentToken, string OfflineLicense)
{
    static readonly Lazy<DesktopDittoSettings> loaded = new(Load);
    internal static DesktopDittoSettings Current => loaded.Value;
    internal bool UseServer => Environment.GetEnvironmentVariable("RR_USE_SERVER") == "1" || OfflineLicense.Length == 0;
    internal bool Configured => DatabaseId.Length > 0 && (UseServer ? ConnectUrl.Length > 0 && DevelopmentToken.Length > 0 : OfflineLicense.Length > 0);

    static DesktopDittoSettings Load()
    {
        var path = Environment.GetEnvironmentVariable("RR_DITTO_PROPERTIES");
        using var stream = string.IsNullOrWhiteSpace(path)
            ? typeof(DesktopDittoSettings).Assembly.GetManifestResourceStream("RuneRaid.DittoClientSettings")
            : File.OpenRead(path);
        var settings = new Dictionary<string, string>();
        if (stream != null)
        {
            using var reader = new StreamReader(stream);
            while (reader.ReadLine() is { } line)
            {
                int equals = line.IndexOf('=');
                if (equals >= 0) settings[line[..equals].Trim()] = line[(equals + 1)..].Trim();
            }
        }
        string Get(string env, string key) => Environment.GetEnvironmentVariable(env) ?? settings.GetValueOrDefault(key, "");
        return new(Get("DITTO_DATABASE_ID", "dittoDatabaseId"), Get("DITTO_CONNECT_URL", "dittoConnectUrl"),
            Get("DITTO_DEVELOPMENT_TOKEN", "dittoDevelopmentToken"), Get("DITTO_OFFLINE_LICENSE", "dittoOfflineLicense"));
    }
}
