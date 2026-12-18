namespace RuneRaid;

internal static class ProfileCheck
{
    public static void Run()
    {
        var directory = Directory.CreateTempSubdirectory("kinbrava-profile-");
        Environment.SetEnvironmentVariable("RR_DESKTOP_DATA", directory.FullName);
        try
        {
            string path = Path.Combine(directory.FullName, "desktop.json");
            var original = Profile.Load();
            string clean = Profile.CleanName("  Ri@ver   Ranger XXX");
            if (clean != "River Ranger" || Profile.NameProblem(clean) != null ||
                Profile.NameProblem(Profile.CleanName("!!")) == null || Profile.NameProblem("nazi") == null)
                throw new InvalidDataException("Hero editor disagrees with the shared name rules");
            original.Name = "nazi";
            original.Save();
            var repaired = Profile.Load();
            if (repaired.Name != "Adventurer" || repaired.Heroes.Single().Name != "Adventurer" ||
                repaired.HeroId != original.HeroId || repaired.DeviceId != original.DeviceId)
                throw new InvalidDataException("Older hero identity was lost or an invalid name reached people");
            original.Name = "Keeper";
            original.NextCode = "previously issued";
            original.AddPrize("finished-run", "saved-code", "saved-hash");
            original.Save();
            original.Name = "After snapshot";
            original.Save();

            File.WriteAllText(path, "{truncated");
            var restored = Profile.Load();
            if (restored.Name != "Keeper" || restored.DeviceId != original.DeviceId ||
                restored.Prizes.Single().Code != "saved-code" || restored.NextCode != "")
                throw new InvalidDataException("The prior identity or prize was lost, or an old code was reused.");
            if (File.ReadAllText(directory.GetFiles("desktop.json.damaged-*").Single().FullName) != "{truncated")
                throw new InvalidDataException("Missing the original damaged bytes.");

            restored.ClearPlayers();
            File.WriteAllText(path, """{"Heroes":null}""");
            var fresh = Profile.Load();
            if (fresh.Prizes.Count != 0 || fresh.DeviceId == original.DeviceId || fresh.RecoveryNotice == null)
                throw new InvalidDataException("Profile reset or recovery without a valid backup failed.");
            if (Profile.Load().DeviceId != fresh.DeviceId)
                throw new InvalidDataException("Recovered identity did not survive a restart.");
            Console.WriteLine("Profile recovery preserved damaged bytes, restored prizes and respected player reset.");
            OldProfileLoadsSoundDefaults(path);
            BadSoundFieldsFallBack(path);
            SoundSurvivesSave();
            Console.WriteLine("Profile SOUND: old profiles read the defaults, bad fields fall back one by one, changes survive a save.");
        }
        finally { directory.Delete(true); }
    }

    static void Expect(bool condition, string message)
    {
        if (!condition) throw new InvalidDataException(message);
    }

    // A desktop.json written before SOUND has no "Sound": the defaults 80 / 60 / 80, on.
    static void OldProfileLoadsSoundDefaults(string path)
    {
        var current = Profile.Load();
        current.Sound = null;
        current.SavePreferences();
        var json = System.Text.Json.Nodes.JsonNode.Parse(File.ReadAllText(path))!.AsObject();
        json.Remove("Sound");
        File.WriteAllText(path, json.ToJsonString());
        var loaded = Profile.Load();
        Expect(loaded.SoundSettings == SoundSettings.Default && loaded.SoundSettings == new SoundSettings(true, 80, 60, 80),
            $"A profile without Sound read {loaded.SoundSettings}, not the defaults");
    }

    // Each bad field falls back on its own and the profile is not marked damaged.
    static void BadSoundFieldsFallBack(string path)
    {
        var json = System.Text.Json.Nodes.JsonNode.Parse(File.ReadAllText(path))!.AsObject();
        json["Sound"] = System.Text.Json.Nodes.JsonNode.Parse("""{"master":"abc","music":150,"on":true}""");
        File.WriteAllText(path, json.ToJsonString());
        var folder = Path.GetDirectoryName(path)!;
        int damaged = Directory.GetFiles(folder, "desktop.json.damaged-*").Length;
        var loaded = Profile.Load();
        var s = loaded.SoundSettings;
        Expect(s.Master == 80 && s.Music == 60 && s.Effects == 80 && s.On, $"Bad Sound fields read as {s}");
        Expect(loaded.RecoveryNotice == null && Directory.GetFiles(folder, "desktop.json.damaged-*").Length == damaged,
            "A bad Sound field marked the profile damaged");
        json["Sound"] = System.Text.Json.Nodes.JsonNode.Parse("""{"master":-1,"music":0,"effects":100.5,"on":"yes"}""");
        File.WriteAllText(path, json.ToJsonString());
        s = Profile.Load().SoundSettings;
        Expect(s == new SoundSettings(true, 80, 0, 80), $"Out-of-range Sound fields read as {s}");
    }

    static void SoundSurvivesSave()
    {
        var profile = Profile.Load();
        profile.SoundSettings = new SoundSettings(false, 30, 0, 100);
        // Read back in memory (no reload): the screen steps from this value.
        Expect(profile.SoundSettings == new SoundSettings(false, 30, 0, 100), $"SOUND set in memory read back as {profile.SoundSettings}");
        profile.SavePreferences();
        var loaded = Profile.Load();
        Expect(loaded.SoundSettings == new SoundSettings(false, 30, 0, 100), $"SOUND did not survive a save: {loaded.SoundSettings}");
        loaded.Save();
        Expect(Profile.Load().SoundSettings == new SoundSettings(false, 30, 0, 100), "SOUND was lost by a hero save");
    }
}
