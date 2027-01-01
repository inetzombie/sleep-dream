package com.sleepdream.app;

/**
 * Offline stereo synthesizer. No samples: oscillators and noise only.
 * Output is interleaved 16-bit stereo.
 */
public final class Synth {
    public static final int SAMPLE_RATE = 44100;

    public static final int TONE_OFF = 0;
    public static final int TONE_BINAURAL = 1;
    public static final int TONE_ISOCHRONIC = 2;

    public static final int NOISE_OFF = 0;
    public static final int NOISE_WHITE = 1;
    public static final int NOISE_PINK = 2;
    public static final int NOISE_BROWN = 3;

    public volatile int toneMode = TONE_BINAURAL;
    public volatile double beatHz = 2.0;
    public volatile double carrierHz = 150.0;
    public volatile float toneLevel = 0.45f;
    public volatile int noiseMode = NOISE_BROWN;
    public volatile float noiseLevel = 0.50f;
    public volatile float master = 0.70f;
    public volatile float cueLevel = 0.16f;
    public volatile boolean cueActive = false;
    /** 0..1 multiplier applied by the sleep-timer fade and by start/stop ramps from outside. */
    public volatile float fade = 1f;

    private double phaseL;
    private double phaseR;
    private double phaseIso;
    private double pulsePhase;
    private double cuePhase;
    private double cueClock;

    private float toneSm;
    private float noiseSm;
    private float masterSm;
    private float cueSm;
    private float fadeSm;
    private float startRamp;

    private final Pink pinkL = new Pink();
    private final Pink pinkR = new Pink();
    private float brownL;
    private float brownR;
    private int rng = 0xA341316C;

    public Synth() {
        startRamp = 0f;
    }

    public void resetRamp() {
        startRamp = 0f;
        cueClock = 0;
    }

    /** Fill {@code frames} stereo frames into out, which must hold frames*2 shorts. */
    public void render(short[] out, int frames) {
        final int toneMode = this.toneMode;
        final int noiseMode = this.noiseMode;
        final double beat = clamp(this.beatHz, 0.1, 40.0);
        final double carrier = clamp(this.carrierHz, 40.0, 800.0);
        final float toneTarget = clamp01(this.toneLevel);
        final float noiseTarget = clamp01(this.noiseLevel);
        final float masterTarget = clamp01(this.master);
        final float cueTarget = this.cueActive ? clamp01(this.cueLevel) : 0f;
        final float fadeTarget = clamp01(this.fade);

        final double twoPi = Math.PI * 2.0;
        final double dL;
        final double dR;
        if (toneMode == TONE_BINAURAL) {
            dL = twoPi * (carrier - beat * 0.5) / SAMPLE_RATE;
            dR = twoPi * (carrier + beat * 0.5) / SAMPLE_RATE;
        } else {
            dL = twoPi * carrier / SAMPLE_RATE;
            dR = dL;
        }
        final double dPulse = beat / SAMPLE_RATE;
        final double smooth = 1.0 - Math.exp(-1.0 / (0.03 * SAMPLE_RATE));
        final float rampStep = 1f / (1.6f * SAMPLE_RATE);

        for (int i = 0; i < frames; i++) {
            if (startRamp < 1f) {
                startRamp += rampStep;
                if (startRamp > 1f) startRamp = 1f;
            }
            toneSm += (toneTarget - toneSm) * smooth;
            noiseSm += (noiseTarget - noiseSm) * smooth;
            masterSm += (masterTarget - masterSm) * smooth;
            cueSm += (cueTarget - cueSm) * smooth;
            fadeSm += (fadeTarget - fadeSm) * smooth;

            float toneL = 0f;
            float toneR = 0f;
            if (toneMode == TONE_BINAURAL) {
                toneL = (float) Math.sin(phaseL);
                toneR = (float) Math.sin(phaseR);
                phaseL += dL;
                phaseR += dR;
            } else if (toneMode == TONE_ISOCHRONIC) {
                float s = (float) Math.sin(phaseIso);
                float env = isochronicEnv(pulsePhase);
                toneL = s * env;
                toneR = toneL;
                phaseIso += dL;
                pulsePhase += dPulse;
                if (pulsePhase >= 1.0) pulsePhase -= 1.0;
            }

            float nL = 0f;
            float nR = 0f;
            if (noiseMode != NOISE_OFF) {
                float wL = white();
                float wR = white();
                if (noiseMode == NOISE_WHITE) {
                    nL = wL * 0.55f;
                    nR = wR * 0.55f;
                } else if (noiseMode == NOISE_PINK) {
                    nL = pinkL.next(wL) * 0.22f;
                    nR = pinkR.next(wR) * 0.22f;
                } else {
                    brownL = (brownL + 0.02f * wL) / 1.02f;
                    brownR = (brownR + 0.02f * wR) / 1.02f;
                    nL = brownL * 3.4f;
                    nR = brownR * 3.4f;
                }
            }

            float cue = 0f;
            if (cueSm > 0.0005f || this.cueActive) {
                cue = cueSample();
            }

            float g = masterSm * fadeSm * startRamp;
            float left = g * (toneL * toneSm * 0.62f + nL * noiseSm * 0.70f + cue * cueSm * 0.55f);
            float right = g * (toneR * toneSm * 0.62f + nR * noiseSm * 0.70f + cue * cueSm * 0.55f);
            out[i * 2] = toShort(softClip(left));
            out[i * 2 + 1] = toShort(softClip(right));
        }
        phaseL = wrap(phaseL);
        phaseR = wrap(phaseR);
        phaseIso = wrap(phaseIso);
    }

    private float cueSample() {
        // Soft chirp: 180 ms rising tone, repeated every 2.4 s while the cue window is open.
        final double period = 2.4;
        final double chirp = 0.20;
        double t = cueClock;
        double local = t % period;
        cueClock += 1.0 / SAMPLE_RATE;
        if (local > chirp) {
            cuePhase = 0;
            return 0f;
        }
        double u = local / chirp;
        double env = Math.sin(Math.PI * u);
        env *= env;
        double freq = 520.0 + 240.0 * u;
        cuePhase += Math.PI * 2.0 * freq / SAMPLE_RATE;
        if (cuePhase > Math.PI * 2.0) cuePhase -= Math.PI * 2.0;
        return (float) (Math.sin(cuePhase) * env);
    }

    public void resetCueClock() {
        cueClock = 0;
        cuePhase = 0;
    }

    static float isochronicEnv(double p) {
        // Smooth trapezoid, ~50% duty, short raised-cosine edges so pulses stay distinct without clicks.
        if (p < 0.06) return (float) (0.5 - 0.5 * Math.cos(Math.PI * (p / 0.06)));
        if (p < 0.46) return 1f;
        if (p < 0.52) return (float) (0.5 + 0.5 * Math.cos(Math.PI * ((p - 0.46) / 0.06)));
        return 0f;
    }

    private float white() {
        // xorshift32
        int x = rng;
        x ^= x << 13;
        x ^= x >>> 17;
        x ^= x << 5;
        rng = x;
        return (x / 2147483648f);
    }

    private static float softClip(float x) {
        if (x > 1f) return 1f;
        if (x < -1f) return -1f;
        return x;
    }

    private static short toShort(float x) {
        int v = Math.round(x * 32767f);
        if (v > 32767) v = 32767;
        if (v < -32768) v = -32768;
        return (short) v;
    }

    private static double wrap(double p) {
        double twoPi = Math.PI * 2.0;
        p %= twoPi;
        if (p < 0) p += twoPi;
        return p;
    }

    private static double clamp(double v, double lo, double hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    /** Paul Kellet economy pink filter. */
    static final class Pink {
        float b0, b1, b2, b3, b4, b5, b6;
        float next(float white) {
            b0 = 0.99886f * b0 + white * 0.0555179f;
            b1 = 0.99332f * b1 + white * 0.0750759f;
            b2 = 0.96900f * b2 + white * 0.1538520f;
            b3 = 0.86650f * b3 + white * 0.3104856f;
            b4 = 0.55000f * b4 + white * 0.5329522f;
            b5 = -0.7616f * b5 - white * 0.0168980f;
            float pink = b0 + b1 + b2 + b3 + b4 + b5 + b6 + white * 0.5362f;
            b6 = white * 0.115926f;
            return pink;
        }
    }
}
