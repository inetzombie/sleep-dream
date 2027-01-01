package com.sleepdream.app;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {
    private static final int BG = 0xFF07090F;
    private static final int CARD = 0xFF121722;
    private static final int TEXT = 0xFFE6E8F0;
    private static final int MUTED = 0xFF8B93A7;
    private static final int ACCENT = 0xFF8EA2FF;
    private static final int CHIP = 0xFF1C2433;
    private static final int CHIP_ON = 0xFF2C3A66;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;

    private int preset = 0; // 0 deep, 1 nap, 2 relax, 3 lucid, 4 custom
    private int toneMode = Synth.TONE_BINAURAL;
    private int band = 0; // 0 delta 1 theta 2 alpha 3 custom
    private double beatHz = 2.0;
    private double carrierHz = 150;
    private float toneLevel = 0.45f;
    private int noiseMode = Synth.NOISE_BROWN;
    private float noiseLevel = 0.50f;
    private float master = 0.70f;
    private int timerMinutes = 90;
    private boolean lucidEnabled = false;
    private int lucidSchedule = 0;
    private int lucidCustomMinutes = 270;
    private float cueLevel = 0.16f;

    private TextView status;
    private TextView beatLabel;
    private TextView carrierLabel;
    private TextView toneLabel;
    private TextView noiseLabel;
    private TextView masterLabel;
    private TextView cueLabel;
    private TextView timerLabel;
    private TextView lucidInfo;
    private SeekBar beatBar;
    private SeekBar carrierBar;
    private Button startBtn;
    private Button pauseBtn;
    private EditText customTimer;
    private EditText customCue;

    private final Button[] presetBtns = new Button[4];
    private final Button[] toneBtns = new Button[3];
    private final Button[] bandBtns = new Button[4];
    private final Button[] noiseBtns = new Button[4];
    private final Button[] timerBtns = new Button[6];
    private final Button[] lucidBtns = new Button[2];
    private Button lucidToggle;

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            refreshStatus();
            ui.postDelayed(this, 500);
        }
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("sleep", MODE_PRIVATE);
        load();
        setContentView(buildUi());
        paintAll();
        pushToService();
    }

    @Override protected void onResume() {
        super.onResume();
        ui.post(ticker);
    }

    @Override protected void onPause() {
        ui.removeCallbacks(ticker);
        save();
        super.onPause();
    }

    private View buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.setFillViewport(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(18), dp(16), dp(28));
        scroll.addView(root, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView title = text("Sleep Dream", 28, TEXT, true);
        root.addView(title);
        TextView sub = text("Offline tones for sleep and dream practice. Nothing leaves the phone.", 13, MUTED, false);
        sub.setPadding(0, dp(4), 0, dp(10));
        root.addView(sub);

        status = text("Stopped", 15, ACCENT, false);
        status.setPadding(0, 0, 0, dp(12));
        root.addView(status);

        root.addView(section("Presets"));
        LinearLayout presets = row();
        String[] pn = {"Deep Sleep", "Nap", "Relax", "Lucid Dream"};
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            presetBtns[i] = chip(pn[i]);
            presetBtns[i].setOnClickListener(v -> applyPreset(idx));
            presets.addView(presetBtns[i], weight());
        }
        root.addView(presets);

        root.addView(section("Tone"));
        LinearLayout tones = row();
        String[] tn = {"Binaural", "Isochronic", "Off"};
        int[] tv = {Synth.TONE_BINAURAL, Synth.TONE_ISOCHRONIC, Synth.TONE_OFF};
        for (int i = 0; i < 3; i++) {
            final int mode = tv[i];
            toneBtns[i] = chip(tn[i]);
            toneBtns[i].setOnClickListener(v -> { toneMode = mode; markCustom(); paintAll(); pushToService(); });
            tones.addView(toneBtns[i], weight());
        }
        root.addView(tones);
        TextView note = text("Binaural needs stereo headphones or earbuds, one channel per ear. Isochronic pulses work if the sound is mixed to mono, or if you wear only one bud.", 12, MUTED, false);
        note.setPadding(0, dp(6), 0, dp(4));
        root.addView(note);

        root.addView(section("Band"));
        LinearLayout bands = row();
        String[] bn = {"Delta", "Theta", "Alpha", "Exact"};
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            bandBtns[i] = chip(bn[i]);
            bandBtns[i].setOnClickListener(v -> {
                band = idx;
                if (idx == 0) beatHz = 2.0;
                if (idx == 1) beatHz = 6.0;
                if (idx == 2) beatHz = 10.0;
                markCustom();
                syncBeatBar();
                paintAll();
                pushToService();
            });
            bands.addView(bandBtns[i], weight());
        }
        root.addView(bands);

        beatLabel = text("", 13, TEXT, false);
        root.addView(beatLabel);
        beatBar = seek(115, 0);
        beatBar.setOnSeekBarChangeListener(new SimpleSeek() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                if (!fromUser) return;
                beatHz = 0.5 + p / 10.0;
                band = bandFor(beatHz);
                markCustom();
                beatLabel.setText(beatText());
                paintBands();
                pushToService();
            }
        });
        root.addView(beatBar);

        carrierLabel = text("", 13, TEXT, false);
        root.addView(carrierLabel);
        carrierBar = seek(320, 0);
        carrierBar.setOnSeekBarChangeListener(new SimpleSeek() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                if (!fromUser) return;
                carrierHz = 80 + p;
                markCustom();
                carrierLabel.setText(carrierText());
                pushToService();
            }
        });
        root.addView(carrierBar);

        toneLabel = text("", 13, TEXT, false);
        root.addView(toneLabel);
        root.addView(levelSeek(() -> toneLevel, v -> toneLevel = v, () -> toneLabel.setText("Tone level  " + pct(toneLevel))));

        root.addView(section("Noise"));
        LinearLayout noises = row();
        String[] nn = {"Off", "White", "Pink", "Brown"};
        for (int i = 0; i < 4; i++) {
            final int mode = i;
            noiseBtns[i] = chip(nn[i]);
            noiseBtns[i].setOnClickListener(v -> { noiseMode = mode; markCustom(); paintAll(); pushToService(); });
            noises.addView(noiseBtns[i], weight());
        }
        root.addView(noises);
        noiseLabel = text("", 13, TEXT, false);
        root.addView(noiseLabel);
        root.addView(levelSeek(() -> noiseLevel, v -> noiseLevel = v, () -> noiseLabel.setText("Noise level  " + pct(noiseLevel))));

        root.addView(section("Master"));
        masterLabel = text("", 13, TEXT, false);
        root.addView(masterLabel);
        root.addView(levelSeek(() -> master, v -> master = v, () -> masterLabel.setText("Master volume  " + pct(master))));

        root.addView(section("Sleep timer"));
        LinearLayout timers = row();
        String[] tm = {"Off", "15", "30", "45", "60", "90"};
        int[] mins = {0, 15, 30, 45, 60, 90};
        for (int i = 0; i < 6; i++) {
            final int m = mins[i];
            timerBtns[i] = chip(tm[i]);
            timerBtns[i].setOnClickListener(v -> { timerMinutes = m; markCustom(); paintAll(); pushToService(); });
            timers.addView(timerBtns[i], weight());
        }
        root.addView(timers);
        timerLabel = text("", 12, MUTED, false);
        timerLabel.setPadding(0, dp(6), 0, dp(4));
        root.addView(timerLabel);

        LinearLayout customRow = row();
        customTimer = edit("minutes");
        customRow.addView(customTimer, weight());
        Button setTimer = chip("Set custom");
        setTimer.setOnClickListener(v -> {
            Integer m = parseInt(customTimer.getText().toString());
            if (m == null || m < 1 || m > 12 * 60) {
                Toast.makeText(this, "Enter 1 to 720 minutes", Toast.LENGTH_SHORT).show();
                return;
            }
            timerMinutes = m;
            markCustom();
            paintAll();
            pushToService();
        });
        customRow.addView(setTimer, weight());
        root.addView(customRow);

        root.addView(section("Lucid / REM cues"));
        lucidToggle = chip("Cues off");
        lucidToggle.setOnClickListener(v -> { lucidEnabled = !lucidEnabled; markCustom(); paintAll(); pushToService(); });
        root.addView(lucidToggle);

        LinearLayout sched = row();
        lucidBtns[0] = chip("4.5h · 6h · 7.5h");
        lucidBtns[1] = chip("One custom delay");
        lucidBtns[0].setOnClickListener(v -> { lucidSchedule = 0; paintAll(); pushToService(); });
        lucidBtns[1].setOnClickListener(v -> { lucidSchedule = 1; paintAll(); pushToService(); });
        sched.addView(lucidBtns[0], weight());
        sched.addView(lucidBtns[1], weight());
        root.addView(sched);

        LinearLayout cueRow = row();
        customCue = edit("delay min");
        cueRow.addView(customCue, weight());
        Button setCue = chip("Set delay");
        setCue.setOnClickListener(v -> {
            Integer m = parseInt(customCue.getText().toString());
            if (m == null || m < 1 || m > 12 * 60) {
                Toast.makeText(this, "Enter 1 to 720 minutes", Toast.LENGTH_SHORT).show();
                return;
            }
            lucidCustomMinutes = m;
            lucidSchedule = 1;
            paintAll();
            pushToService();
        });
        cueRow.addView(setCue, weight());
        root.addView(cueRow);

        cueLabel = text("", 13, TEXT, false);
        root.addView(cueLabel);
        root.addView(levelSeek(() -> cueLevel, v -> cueLevel = v, () -> cueLabel.setText("Cue volume  " + pct(cueLevel))));

        lucidInfo = text("", 12, MUTED, false);
        lucidInfo.setPadding(0, dp(4), 0, dp(8));
        root.addView(lucidInfo);

        LinearLayout controls = row();
        startBtn = chip("Start");
        pauseBtn = chip("Pause");
        Button stopBtn = chip("Stop");
        startBtn.setOnClickListener(v -> startSession());
        pauseBtn.setOnClickListener(v -> togglePause());
        stopBtn.setOnClickListener(v -> stopSession());
        controls.addView(startBtn, weight());
        controls.addView(pauseBtn, weight());
        controls.addView(stopBtn, weight());
        root.addView(controls);

        TextView foot = text("Not a medical device. Keep volume low, especially overnight. v1.0.0 · MIT · der_zuhalter", 11, MUTED, false);
        foot.setPadding(0, dp(16), 0, 0);
        root.addView(foot);
        return scroll;
    }

    private void applyPreset(int idx) {
        preset = idx;
        switch (idx) {
            case 0: // Deep Sleep
                toneMode = Synth.TONE_BINAURAL;
                band = 0;
                beatHz = 2.0;
                carrierHz = 140;
                toneLevel = 0.42f;
                noiseMode = Synth.NOISE_BROWN;
                noiseLevel = 0.55f;
                timerMinutes = 90;
                lucidEnabled = false;
                break;
            case 1: // Nap
                toneMode = Synth.TONE_BINAURAL;
                band = 1;
                beatHz = 6.0;
                carrierHz = 160;
                toneLevel = 0.40f;
                noiseMode = Synth.NOISE_PINK;
                noiseLevel = 0.45f;
                timerMinutes = 30;
                lucidEnabled = false;
                break;
            case 2: // Relax
                toneMode = Synth.TONE_BINAURAL;
                band = 2;
                beatHz = 10.0;
                carrierHz = 180;
                toneLevel = 0.38f;
                noiseMode = Synth.NOISE_PINK;
                noiseLevel = 0.35f;
                timerMinutes = 30;
                lucidEnabled = false;
                break;
            case 3: // Lucid Dream
                toneMode = Synth.TONE_BINAURAL;
                band = 1;
                beatHz = 5.0;
                carrierHz = 150;
                toneLevel = 0.32f;
                noiseMode = Synth.NOISE_BROWN;
                noiseLevel = 0.40f;
                timerMinutes = 0;
                lucidEnabled = true;
                lucidSchedule = 0;
                cueLevel = 0.14f;
                break;
        }
        syncBeatBar();
        if (carrierBar != null) carrierBar.setProgress((int) Math.round(carrierHz - 80));
        paintAll();
        save();
        pushToService();
    }

    private void startSession() {
        save();
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 7);
        }
        pushToService();
        PlaybackService svc = PlaybackService.instance;
        if (svc != null && svc.state == PlaybackService.STATE_PAUSED) {
            send(PlaybackService.ACTION_RESUME);
            return;
        }
        Intent i = new Intent(this, PlaybackService.class).setAction(PlaybackService.ACTION_START);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
        else startService(i);
    }

    private void togglePause() {
        PlaybackService svc = PlaybackService.instance;
        if (svc == null || svc.state == PlaybackService.STATE_IDLE) return;
        send(svc.state == PlaybackService.STATE_PLAYING ? PlaybackService.ACTION_PAUSE : PlaybackService.ACTION_RESUME);
    }

    private void stopSession() {
        PlaybackService svc = PlaybackService.instance;
        if (svc == null) return;
        send(PlaybackService.ACTION_STOP);
    }

    private void send(String action) {
        Intent i = new Intent(this, PlaybackService.class).setAction(action);
        startService(i);
    }

    private void pushToService() {
        PlaybackService svc = PlaybackService.instance;
        if (svc == null) return;
        svc.toneMode = toneMode;
        svc.beatHz = beatHz;
        svc.carrierHz = carrierHz;
        svc.toneLevel = toneLevel;
        svc.noiseMode = noiseMode;
        svc.noiseLevel = noiseLevel;
        svc.master = master;
        svc.timerMinutes = timerMinutes;
        svc.lucidEnabled = lucidEnabled;
        svc.lucidSchedule = lucidSchedule;
        svc.lucidCustomMinutes = lucidCustomMinutes;
        svc.cueLevel = cueLevel;
        svc.presetName = presetName();
    }

    private void refreshStatus() {
        PlaybackService svc = PlaybackService.instance;
        if (svc != null && svc.state != PlaybackService.STATE_IDLE) {
            // Apply any edits made before the service existed, and keep live edits.
            pushToService();
        }
        if (svc == null || svc.state == PlaybackService.STATE_IDLE) {
            status.setText("Stopped · " + presetName());
            startBtn.setText("Start");
            pauseBtn.setText("Pause");
            lucidInfo.setText(lucidHelp());
            return;
        }
        String st = svc.state == PlaybackService.STATE_PLAYING ? "Playing" : "Paused";
        String timer = svc.timerMinutes > 0 ? PlaybackService.formatDur(svc.timerRemainingMs()) + " left" : "until stopped";
        status.setText(st + " · " + svc.presetName + " · " + timer);
        startBtn.setText(svc.state == PlaybackService.STATE_PAUSED ? "Resume" : "Playing");
        pauseBtn.setText(svc.state == PlaybackService.STATE_PAUSED ? "Resume" : "Pause");
        lucidInfo.setText(svc.nextCueLabel() + "\n" + lucidHelp());
    }

    private String lucidHelp() {
        return "Cues are soft chirps for about 45 seconds, timed from when you press Start. Leave the timer Off, or longer than the last cue, or the fade will end the session first.";
    }

    private void paintAll() {
        for (int i = 0; i < presetBtns.length; i++) paint(presetBtns[i], preset == i);
        paint(toneBtns[0], toneMode == Synth.TONE_BINAURAL);
        paint(toneBtns[1], toneMode == Synth.TONE_ISOCHRONIC);
        paint(toneBtns[2], toneMode == Synth.TONE_OFF);
        paintBands();
        for (int i = 0; i < noiseBtns.length; i++) paint(noiseBtns[i], noiseMode == i);
        int[] mins = {0, 15, 30, 45, 60, 90};
        for (int i = 0; i < timerBtns.length; i++) paint(timerBtns[i], timerMinutes == mins[i]);
        paint(lucidToggle, lucidEnabled);
        lucidToggle.setText(lucidEnabled ? "Cues on" : "Cues off");
        paint(lucidBtns[0], lucidSchedule == 0);
        paint(lucidBtns[1], lucidSchedule == 1);
        beatLabel.setText(beatText());
        carrierLabel.setText(carrierText());
        toneLabel.setText("Tone level  " + pct(toneLevel));
        noiseLabel.setText("Noise level  " + pct(noiseLevel));
        masterLabel.setText("Master volume  " + pct(master));
        cueLabel.setText("Cue volume  " + pct(cueLevel));
        if (timerMinutes <= 0) timerLabel.setText("Timer off. Playback continues until you stop it. Fade-out uses the last 2 minutes, or less on short timers.");
        else timerLabel.setText("Stops after " + timerMinutes + " min, with a gradual fade at the end.");
        syncBeatBar();
        if (carrierBar != null) carrierBar.setProgress((int) Math.round(carrierHz - 80));
    }

    private void paintBands() {
        for (int i = 0; i < bandBtns.length; i++) paint(bandBtns[i], band == i);
    }

    private void syncBeatBar() {
        if (beatBar == null) return;
        int p = (int) Math.round((beatHz - 0.5) * 10.0);
        if (p < 0) p = 0;
        if (p > 115) p = 115;
        beatBar.setProgress(p);
    }

    private String beatText() {
        String bandName = band == 0 ? "Delta" : band == 1 ? "Theta" : band == 2 ? "Alpha" : "Custom";
        return "Beat  " + String.format(java.util.Locale.US, "%.1f Hz", beatHz) + "  ·  " + bandName + "   (0.5–12 Hz)";
    }

    private String carrierText() {
        return "Carrier  " + Math.round(carrierHz) + " Hz   (80–400 Hz)";
    }

    private int bandFor(double hz) {
        if (hz >= 0.5 && hz < 4.0) return 0;
        if (hz >= 4.0 && hz < 8.0) return 1;
        if (hz >= 8.0 && hz <= 12.0) return 2;
        return 3;
    }

    private void markCustom() { preset = 4; save(); }

    private String presetName() {
        switch (preset) {
            case 0: return "Deep Sleep";
            case 1: return "Nap";
            case 2: return "Relax";
            case 3: return "Lucid Dream";
            default: return "Custom";
        }
    }

    private void load() {
        preset = prefs.getInt("preset", 0);
        toneMode = prefs.getInt("toneMode", Synth.TONE_BINAURAL);
        band = prefs.getInt("band", 0);
        beatHz = prefs.getFloat("beatHz", 2f);
        carrierHz = prefs.getFloat("carrierHz", 140f);
        toneLevel = prefs.getFloat("toneLevel", 0.42f);
        noiseMode = prefs.getInt("noiseMode", Synth.NOISE_BROWN);
        noiseLevel = prefs.getFloat("noiseLevel", 0.55f);
        master = prefs.getFloat("master", 0.70f);
        timerMinutes = prefs.getInt("timerMinutes", 90);
        lucidEnabled = prefs.getBoolean("lucidEnabled", false);
        lucidSchedule = prefs.getInt("lucidSchedule", 0);
        lucidCustomMinutes = prefs.getInt("lucidCustomMinutes", 270);
        cueLevel = prefs.getFloat("cueLevel", 0.16f);
    }

    private void save() {
        prefs.edit()
                .putInt("preset", preset)
                .putInt("toneMode", toneMode)
                .putInt("band", band)
                .putFloat("beatHz", (float) beatHz)
                .putFloat("carrierHz", (float) carrierHz)
                .putFloat("toneLevel", toneLevel)
                .putInt("noiseMode", noiseMode)
                .putFloat("noiseLevel", noiseLevel)
                .putFloat("master", master)
                .putInt("timerMinutes", timerMinutes)
                .putBoolean("lucidEnabled", lucidEnabled)
                .putInt("lucidSchedule", lucidSchedule)
                .putInt("lucidCustomMinutes", lucidCustomMinutes)
                .putFloat("cueLevel", cueLevel)
                .apply();
    }

    private interface FloatGet { float get(); }
    private interface FloatSet { void set(float v); }
    private interface LabelRefresh { void run(); }

    private SeekBar levelSeek(FloatGet get, FloatSet set, LabelRefresh label) {
        SeekBar bar = seek(100, Math.round(get.get() * 100));
        bar.setOnSeekBarChangeListener(new SimpleSeek() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                if (!fromUser) return;
                set.set(p / 100f);
                markCustom();
                label.run();
                pushToService();
            }
        });
        bar.setTag(get);
        return bar;
    }

    private SeekBar seek(int max, int progress) {
        SeekBar s = new SeekBar(this);
        s.setMax(max);
        s.setProgress(progress);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(2);
        lp.bottomMargin = dp(6);
        s.setLayoutParams(lp);
        return s;
    }

    private abstract static class SimpleSeek implements SeekBar.OnSeekBarChangeListener {
        @Override public void onStartTrackingTouch(SeekBar seekBar) {}
        @Override public void onStopTrackingTouch(SeekBar seekBar) {}
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setPadding(0, dp(4), 0, dp(4));
        return r;
    }

    private LinearLayout.LayoutParams weight() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(3), 0, dp(3), 0);
        return lp;
    }

    private TextView section(String s) {
        TextView t = text(s, 13, MUTED, true);
        t.setPadding(0, dp(14), 0, dp(4));
        t.setAllCaps(true);
        t.setLetterSpacing(0.08f);
        return t;
    }

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private Button chip(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(12);
        b.setTextColor(TEXT);
        b.setPadding(dp(4), dp(8), dp(4), dp(8));
        b.setMinHeight(dp(42));
        paint(b, false);
        return b;
    }

    private void paint(Button b, boolean on) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(on ? CHIP_ON : CHIP);
        d.setCornerRadius(dp(12));
        d.setStroke(dp(1), on ? ACCENT : 0xFF243044);
        b.setBackground(d);
        b.setTextColor(on ? Color.WHITE : TEXT);
    }

    private EditText edit(String hint) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setHintTextColor(MUTED);
        e.setTextColor(TEXT);
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setTextSize(14);
        return e;
    }

    private static Integer parseInt(String s) {
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return null; }
    }

    private static String pct(float v) {
        return Math.round(v * 100) + "%";
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
