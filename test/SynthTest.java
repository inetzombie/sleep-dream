import com.sleepdream.app.Synth;

public class SynthTest {
    static int fails = 0;

    public static void main(String[] args) {
        binaural();
        isochronic();
        noise();
        cue();
        if (fails > 0) {
            System.out.println("FAILED " + fails);
            System.exit(1);
        }
        System.out.println("ALL PASSED");
    }

    static void binaural() {
        Synth s = new Synth();
        s.toneMode = Synth.TONE_BINAURAL;
        s.beatHz = 4.0;
        s.carrierHz = 150;
        s.toneLevel = 1f;
        s.noiseMode = Synth.NOISE_OFF;
        s.noiseLevel = 0;
        s.master = 1f;
        s.cueActive = false;
        int seconds = 4;
        short[] buf = render(s, seconds);
        // skip ramp
        double fl = freq(buf, 0, Synth.SAMPLE_RATE, seconds * Synth.SAMPLE_RATE);
        double fr = freq(buf, 1, Synth.SAMPLE_RATE, seconds * Synth.SAMPLE_RATE);
        System.out.printf("binaural L=%.2f R=%.2f diff=%.2f%n", fl, fr, fr - fl);
        check(Math.abs(fl - 148.0) < 0.6, "left carrier");
        check(Math.abs(fr - 152.0) < 0.6, "right carrier");
        check(Math.abs((fr - fl) - 4.0) < 0.4, "beat offset");
    }

    static void isochronic() {
        Synth s = new Synth();
        s.toneMode = Synth.TONE_ISOCHRONIC;
        s.beatHz = 6.0;
        s.carrierHz = 160;
        s.toneLevel = 1f;
        s.noiseMode = Synth.NOISE_OFF;
        s.master = 1f;
        int seconds = 5;
        short[] buf = render(s, seconds);
        // envelope via block RMS
        int block = Synth.SAMPLE_RATE / 200; // 5 ms
        int start = Synth.SAMPLE_RATE; // skip ramp
        int blocks = (seconds * Synth.SAMPLE_RATE - start) / block;
        double[] env = new double[blocks];
        for (int b = 0; b < blocks; b++) {
            double acc = 0;
            for (int i = 0; i < block; i++) {
                int idx = (start + b * block + i) * 2;
                double v = buf[idx] / 32768.0;
                acc += v * v;
            }
            env[b] = Math.sqrt(acc / block);
        }
        int peaks = 0;
        double thresh = 0.08;
        boolean high = false;
        for (double e : env) {
            if (!high && e > thresh) { high = true; peaks++; }
            else if (high && e < thresh * 0.4) high = false;
        }
        double dur = blocks * block / (double) Synth.SAMPLE_RATE;
        double rate = peaks / dur;
        double fl = freq(buf, 0, start, seconds * Synth.SAMPLE_RATE);
        double fr = freq(buf, 1, start, seconds * Synth.SAMPLE_RATE);
        // channels should match
        int diff = 0;
        for (int i = start; i < seconds * Synth.SAMPLE_RATE; i++) {
            if (buf[i * 2] != buf[i * 2 + 1]) diff++;
        }
        System.out.printf("isochronic pulseRate=%.2f L=%.1f R=%.1f channelDiffs=%d%n", rate, fl, fr, diff);
        check(Math.abs(rate - 6.0) < 0.4, "isochronic rate");
        check(diff == 0, "isochronic mono");
    }

    static void noise() {
        for (int mode : new int[]{Synth.NOISE_WHITE, Synth.NOISE_PINK, Synth.NOISE_BROWN}) {
            Synth s = new Synth();
            s.toneMode = Synth.TONE_OFF;
            s.noiseMode = mode;
            s.noiseLevel = 1f;
            s.master = 1f;
            int seconds = 3;
            short[] buf = render(s, seconds);
            double low = bandEnergy(buf, Synth.SAMPLE_RATE, 3 * Synth.SAMPLE_RATE, 40, 200);
            double high = bandEnergy(buf, Synth.SAMPLE_RATE, 3 * Synth.SAMPLE_RATE, 2000, 6000);
            double rms = rms(buf, Synth.SAMPLE_RATE, 3 * Synth.SAMPLE_RATE);
            System.out.printf("noise mode=%d rms=%.4f low/high=%.2f%n", mode, rms, low / Math.max(1e-12, high));
            check(rms > 0.01, "noise audible " + mode);
            if (mode == Synth.NOISE_WHITE) check(low / high < 8, "white not too tilted");
            if (mode == Synth.NOISE_BROWN) check(low / high > 20, "brown tilted low");
            if (mode == Synth.NOISE_PINK) check(low / high > 2 && low / high < 80, "pink between");
        }
    }

    static void cue() {
        Synth s = new Synth();
        s.toneMode = Synth.TONE_OFF;
        s.noiseMode = Synth.NOISE_OFF;
        s.master = 1f;
        s.cueLevel = 1f;
        s.cueActive = true;
        s.resetCueClock();
        short[] buf = render(s, 3);
        double rms = rms(buf, Synth.SAMPLE_RATE, 3 * Synth.SAMPLE_RATE);
        // chirps are intermittent
        int loud = 0, quiet = 0;
        int block = 441;
        for (int i = Synth.SAMPLE_RATE; i + block < 3 * Synth.SAMPLE_RATE; i += block) {
            double r = rms(buf, i, i + block);
            if (r > 0.02) loud++; else quiet++;
        }
        System.out.printf("cue rms=%.4f loudBlocks=%d quietBlocks=%d%n", rms, loud, quiet);
        check(rms > 0.005, "cue audible");
        check(loud > 2 && quiet > loud, "cue is pulsed");
    }

    static short[] render(Synth s, int seconds) {
        int frames = seconds * Synth.SAMPLE_RATE;
        short[] all = new short[frames * 2];
        short[] tmp = new short[1024 * 2];
        int done = 0;
        while (done < frames) {
            int n = Math.min(1024, frames - done);
            s.render(tmp, n);
            System.arraycopy(tmp, 0, all, done * 2, n * 2);
            done += n;
        }
        return all;
    }

    static double freq(short[] buf, int ch, int start, int end) {
        int crossings = 0;
        double prev = buf[start * 2 + ch];
        for (int i = start + 1; i < end; i++) {
            double v = buf[i * 2 + ch];
            if (prev < 0 && v >= 0) crossings++;
            prev = v;
        }
        double dur = (end - start) / (double) Synth.SAMPLE_RATE;
        return crossings / dur;
    }

    static double rms(short[] buf, int start, int end) {
        double acc = 0;
        int n = 0;
        for (int i = start; i < end; i++) {
            double v = buf[i * 2] / 32768.0;
            acc += v * v;
            n++;
        }
        return Math.sqrt(acc / Math.max(1, n));
    }

    static double bandEnergy(short[] buf, int start, int end, double f0, double f1) {
        // coarse DFT bins
        double energy = 0;
        int n = end - start;
        for (double f = f0; f <= f1; f += 20) {
            double re = 0, im = 0;
            for (int i = 0; i < n; i++) {
                double v = buf[(start + i) * 2] / 32768.0;
                double a = 2 * Math.PI * f * i / Synth.SAMPLE_RATE;
                re += v * Math.cos(a);
                im += v * Math.sin(a);
            }
            energy += re * re + im * im;
        }
        return energy;
    }

    static void check(boolean ok, String name) {
        if (!ok) {
            fails++;
            System.out.println("FAIL " + name);
        } else {
            System.out.println("ok " + name);
        }
    }
}
