using System.Text.Json.Nodes;
using Microsoft.Xna.Framework.Input;
using Runeraid.V1;

namespace RuneRaid;

internal sealed partial class DesktopGame
{
    // Graphical check: use the normal packet handler, keyboard selection and result button in a real game window.
    internal static void CheckTournamentInput()
    {
        using var game = new DesktopGame();
        game.RunOneFrame();
        game.page = Page.Tournament;
        const string match = "r1m0";
        var roster = JsonNode.Parse("""{"seats":[{"slot":0,"name":"A","heroClass":"mage","portraitId":"1"},{"slot":1,"name":"B","heroClass":"rogue","portraitId":"2"}]}""");
        void Packet(Envelope e) => game.ReceiveEvent(e, roster);
        void Phase(TourneyPhase phase, TourneyOutcome? result = null) =>
            Packet(new() { TourneyMatch = new() { MatchId = match, Phase = phase, MsLeft = 1000, Outcome = result } });
        void State()
        {
            var state = new TourneyState { MatchId = match, Hand = { 21, 22 } };
            state.Heroes.Add(new TourneyHeroState { Slot = 0, Hp = 50, MaxHp = 50 });
            state.Heroes.Add(new TourneyHeroState { Slot = 1, Hp = 50, MaxHp = 50 });
            Packet(new() { TourneyState = state });
        }
        void CheckKey()
        {
            game.SelectCardByKey(new KeyboardState(Keys.D2));
            if (game.selected != 22) throw new InvalidDataException("The live tournament fighter could not select the second card");
        }
        Packet(new() { TourneyWelcome = new() { MatchId = match, Role = TourneyRole.Fighter } });
        Phase(TourneyPhase.Live); State(); CheckKey();
        Phase(TourneyPhase.Called); State();
        if (game.duel != null || game.selected != 0 || game.FighterLocked) throw new InvalidDataException("Restart kept the previous duel");
        Phase(TourneyPhase.Countdown); Phase(TourneyPhase.Live); State(); CheckKey();
        foreach (bool dismiss in new[] { false, true })
        {
            Phase(TourneyPhase.Replay, new TourneyOutcome { WinnerSlot = -1 });
            Phase(TourneyPhase.Called);
            game.RunOneFrame();
            var resultButton = game.buttons.Single(b => b.Name == "Tournament ladder");
            if (dismiss) resultButton.Press();
            Phase(TourneyPhase.Countdown); Phase(TourneyPhase.Live); State(); CheckKey();
            if (game.outcome.Length != 0 || game.currentMatch != match || !game.FighterLocked)
                throw new InvalidDataException("A new attempt retained its replay result");
        }
        foreach (var stale in new[] { """{"status":"pending"}""", """{"status":"done","winner":1}""" })
        {
            roster!["verdicts"] = new JsonObject { [match] = JsonNode.Parse(stale) };
            game.ApplyTournamentVerdict(roster);
            Phase(TourneyPhase.Called); Phase(TourneyPhase.Countdown); Phase(TourneyPhase.Live);
            game.ApplyTournamentVerdict(roster);
            State(); CheckKey();
            roster["verdicts"]![match] = new JsonObject { ["status"] = "live" };
            game.ApplyTournamentVerdict(roster);
            roster["verdicts"]![match] = new JsonObject { ["status"] = "done", ["winner"] = 0 };
            game.ApplyTournamentVerdict(roster);
            if (game.outcome != "You won!") throw new InvalidDataException("A fresh document result was ignored");
        }
        Packet(new() { TourneyWelcome = new() { MatchId = match, Role = TourneyRole.Spectator } });
        game.selected = 0;
        game.SelectCardByKey(new KeyboardState(Keys.D1));
        if (game.selected != 0) throw new InvalidDataException("A spectator selected a fighter card");
        Console.WriteLine("Tournament input, restart, retained replay and dismissed replay passed");
    }
}
