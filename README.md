# Sleep Dream

Offline Android app that synthesizes sleep and dream-practice audio. No samples, no network, no bundled audio files. Version 1.0.0.

## Features

- **Binaural beats:** stereo carrier with a left/right offset. Delta, theta, and alpha presets, or an exact beat from 0.5 to 12 Hz. Carrier adjustable from 80 to 400 Hz.
- **Isochronic pulses:** the same beat as an amplitude pulse on both channels, for mono Bluetooth or one earbud.
- **Noise:** white, pink, and brown, mixed under the tone.
- **Presets:** Deep Sleep (2 Hz delta + brown noise, 90 min), Nap (6 Hz theta + pink, 30 min), Relax (10 Hz alpha + pink, 30 min), Lucid Dream (5 Hz theta + brown, timer off, REM cues on).
- **Sleep timer:** Off, 15, 30, 45, 60, 90 minutes, or a custom length from 1 to 720 minutes. Gradual fade over the last 2 minutes, shorter on short timers.
- **Lucid / REM cues:** optional soft chirps for about 45 seconds at 4.5 h, 6 h, and 7.5 h after Start, or after one custom delay. Separate cue volume.
- **Playback:** master volume, foreground media service, partial wake lock so audio continues with the screen off, notification and media session with pause/resume and stop. Pauses if headphones disconnect.
- Dark UI for night use.

## Caveats

- Binaural beats need stereo playback with a different channel in each ear. Many Bluetooth links stay stereo, but a mono mix, a single bud, or some ANC modes collapse the two channels. Use isochronic pulses in that case.
- REM times are estimates from session start, not measured sleep stages.
- Not a medical device. Keep the volume low overnight.
- Not tested on a physical phone in this build environment. Synthesizer output was checked on the JVM.

## Build

Requires Android SDK 35 and a debug keystore at `/home/box/.android/debug.keystore`.

```bash
./build.sh
```

Output: `SleepDream.apk` (debug-signed).

Synthesizer check:

```bash
javac -source 11 -target 11 -d /tmp/sleepdream-test app/src/main/java/com/sleepdream/app/Synth.java test/SynthTest.java
java -cp /tmp/sleepdream-test SynthTest
```

## License

MIT. Copyright (c) 2026 der_zuhalter.
