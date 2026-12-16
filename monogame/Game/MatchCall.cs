using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Audio;
using Microsoft.Xna.Framework.Input;

namespace RuneRaid;

internal sealed class MatchCall : IDisposable
{
    readonly HashSet<(string Tournament, string Match)> heard = [];
    SoundEffect? chime;
    long stopVibration;

    public void Play(string tournament, string match)
    {
        if (string.IsNullOrEmpty(match) || !heard.Add((tournament, match))) return;
        if (GamePad.SetVibration(PlayerIndex.One, .35f, .35f)) stopVibration = Environment.TickCount64 + 300;
        try
        {
            if (chime == null)
            {
                const int rate = 22050, samples = rate / 5;
                byte[] sound = new byte[2 * samples];
                for (int i = 0; i < samples; i++)
                {
                    float envelope = Math.Min(1, i / 160f) * (1 - i / (float)samples);
                    short value = (short)(7500 * envelope * Math.Sin(Math.Tau * 660 * i / rate));
                    System.Buffers.Binary.BinaryPrimitives.WriteInt16LittleEndian(sound.AsSpan(2 * i), value);
                }
                chime = new SoundEffect(sound, rate, AudioChannels.Mono);
            }
            chime.Play();
        }
        catch (NoAudioHardwareException) { }
    }

    public void Update()
    {
        if (stopVibration != 0 && Environment.TickCount64 >= stopVibration) Stop();
    }

    void Stop()
    {
        if (stopVibration != 0) GamePad.SetVibration(PlayerIndex.One, 0, 0);
        stopVibration = 0;
    }

    public void Dispose() { Stop(); chime?.Dispose(); }
}
