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
        }
        finally { directory.Delete(true); }
    }
}
