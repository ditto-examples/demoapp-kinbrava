using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Audio;
using Microsoft.Xna.Framework.Input;

namespace RuneRaid;

internal sealed class MatchCall : IDisposable
{
    readonly HashSet<(string Tournament, string Match)> heard = [];
    SoundEffect? chime;
    long stopVibration;

    /// YOU'RE UP, once per tournament and match: the pad vibrates; `sting.youre_up` plays when the sting will be heard
    /// (`stingAudible`: SOUND on, Master and Music above 0), otherwise the synthesized chime, so a muted game still calls.
    /// A headless player (no audio device, or the checks) plays no chime either: nothing could be heard, and the checks
    /// stay silent.
    public void Play(string tournament, string match, SoundPlayer? sound, bool stingAudible)
    {
        if (string.IsNullOrEmpty(match) || !heard.Add((tournament, match))) return;
        if (GamePad.SetVibration(PlayerIndex.One, .35f, .35f)) stopVibration = Environment.TickCount64 + 300;
        if (sound != null && stingAudible)
        {
            sound.Cue("sting.youre_up");
            return;
        }
        if (sound is { HasDevice: false }) return;
        try
        {
            if (chime == null)
            {
                const int rate = 22050, samples = rate / 5;
                byte[] wave = new byte[2 * samples];
                for (int i = 0; i < samples; i++)
                {
                    float envelope = Math.Min(1, i / 160f) * (1 - i / (float)samples);
                    short value = (short)(7500 * envelope * Math.Sin(Math.Tau * 660 * i / rate));
                    System.Buffers.Binary.BinaryPrimitives.WriteInt16LittleEndian(wave.AsSpan(2 * i), value);
                }
                chime = new SoundEffect(wave, rate, AudioChannels.Mono);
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
