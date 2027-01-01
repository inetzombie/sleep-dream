package com.sleepdream.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;

public class PlaybackService extends Service {
    public static final String ACTION_START = "com.sleepdream.app.START";
    public static final String ACTION_PAUSE = "com.sleepdream.app.PAUSE";
    public static final String ACTION_RESUME = "com.sleepdream.app.RESUME";
    public static final String ACTION_STOP = "com.sleepdream.app.STOP";
    public static final String ACTION_TOGGLE = "com.sleepdream.app.TOGGLE";

    public static final int STATE_IDLE = 0;
    public static final int STATE_PLAYING = 1;
    public static final int STATE_PAUSED = 2;

    private static final String CHANNEL = "sleep_playback";
    private static final int NOTIF_ID = 41;

    public static volatile PlaybackService instance;

    public final Synth synth = new Synth();

    public volatile int state = STATE_IDLE;
    public volatile String presetName = "Custom";

    // Live mix, copied onto the synth by the audio thread.
    public volatile int toneMode = Synth.TONE_BINAURAL;
    public volatile double beatHz = 2.0;
    public volatile double carrierHz = 150.0;
    public volatile float toneLevel = 0.45f;
    public volatile int noiseMode = Synth.NOISE_BROWN;
    public volatile float noiseLevel = 0.50f;
    public volatile float master = 0.70f;

    public volatile int timerMinutes = 90; // 0 = until stopped
    public volatile boolean lucidEnabled = false;
    public volatile int lucidSchedule = 0; // 0 = REM windows, 1 = single custom delay
    public volatile int lucidCustomMinutes = 270;
    public volatile float cueLevel = 0.16f;

    private volatile boolean runningThread;
    private volatile boolean stopFade;
    private Thread audioThread;
    private AudioTrack track;
    private PowerManager.WakeLock wakeLock;
    private MediaSession session;
    private AudioManager audioManager;
    private AudioFocusRequest focusRequest;
    private boolean noisyRegistered;

    private long sessionStartElapsed;
    private long playedMs;
    private long lastTickElapsed;
    private volatile long timerRemainMs = -1;
    private volatile boolean cueWindow;

    private final BroadcastReceiver noisy = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction())) {
                pausePlayback();
            }
        }
    };

    private final AudioManager.OnAudioFocusChangeListener focusListener = change -> {
        if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            pausePlayback();
        } else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
            duck = 0.35f;
        } else if (change == AudioManager.AUDIOFOCUS_GAIN) {
            duck = 1f;
        }
    };
    private volatile float duck = 1f;

    @Override public void onCreate() {
        super.onCreate();
        instance = this;
        audioManager = (AudioManager) getSystemService(AUDIO_SERVICE);
        createChannel();
        session = new MediaSession(this, "SleepDream");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { resumePlayback(); }
            @Override public void onPause() { pausePlayback(); }
            @Override public void onStop() { stopPlayback(); }
        });
        session.setActive(true);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_START;
        if (action == null) action = ACTION_START;
        switch (action) {
            case ACTION_PAUSE:
                pausePlayback();
                break;
            case ACTION_RESUME:
                resumePlayback();
                break;
            case ACTION_TOGGLE:
                if (state == STATE_PLAYING) pausePlayback();
                else if (state == STATE_PAUSED) resumePlayback();
                break;
            case ACTION_STOP:
                stopPlayback();
                break;
            case ACTION_START:
            default:
                startPlayback();
                break;
        }
        return START_NOT_STICKY;
    }

    @Override public IBinder onBind(Intent intent) { return null; }


    private void loadPrefs() {
        android.content.SharedPreferences p = getSharedPreferences("sleep", MODE_PRIVATE);
        toneMode = p.getInt("toneMode", toneMode);
        beatHz = p.getFloat("beatHz", (float) beatHz);
        carrierHz = p.getFloat("carrierHz", (float) carrierHz);
        toneLevel = p.getFloat("toneLevel", toneLevel);
        noiseMode = p.getInt("noiseMode", noiseMode);
        noiseLevel = p.getFloat("noiseLevel", noiseLevel);
        master = p.getFloat("master", master);
        timerMinutes = p.getInt("timerMinutes", timerMinutes);
        lucidEnabled = p.getBoolean("lucidEnabled", lucidEnabled);
        lucidSchedule = p.getInt("lucidSchedule", lucidSchedule);
        lucidCustomMinutes = p.getInt("lucidCustomMinutes", lucidCustomMinutes);
        cueLevel = p.getFloat("cueLevel", cueLevel);
        int preset = p.getInt("preset", 0);
        switch (preset) {
            case 0: presetName = "Deep Sleep"; break;
            case 1: presetName = "Nap"; break;
            case 2: presetName = "Relax"; break;
            case 3: presetName = "Lucid Dream"; break;
            default: presetName = "Custom"; break;
        }
    }

    @Override public void onDestroy() {
        stopPlayback();
        if (session != null) session.release();
        instance = null;
        super.onDestroy();
    }

    public synchronized void startPlayback() {
        if (state == STATE_PLAYING) {
            updateNotification();
            return;
        }
        if (state == STATE_PAUSED) {
            resumePlayback();
            return;
        }
        loadPrefs();
        playedMs = 0;
        sessionStartElapsed = SystemClock.elapsedRealtime();
        lastTickElapsed = sessionStartElapsed;
        stopFade = false;
        synth.resetRamp();
        synth.fade = 1f;
        if (!requestFocus()) {
            // Still play; focus is best-effort.
        }
        startForegroundNow();
        acquireWake();
        registerNoisy();
        state = STATE_PLAYING;
        startThread();
        updateNotification();
    }

    public synchronized void pausePlayback() {
        if (state != STATE_PLAYING) return;
        tickClocks();
        state = STATE_PAUSED;
        if (track != null) {
            try { track.pause(); } catch (Exception ignored) {}
        }
        releaseWake();
        updateNotification();
    }

    public synchronized void resumePlayback() {
        if (state != STATE_PAUSED) {
            if (state == STATE_IDLE) startPlayback();
            return;
        }
        lastTickElapsed = SystemClock.elapsedRealtime();
        requestFocus();
        acquireWake();
        state = STATE_PLAYING;
        if (track != null) {
            try { track.play(); } catch (Exception ignored) {}
        }
        updateNotification();
    }

    public synchronized void stopPlayback() {
        if (state == STATE_IDLE && audioThread == null) {
            stopForeground(true);
            stopSelf();
            return;
        }
        state = STATE_IDLE;
        runningThread = false;
        if (audioThread != null) {
            try { audioThread.join(800); } catch (InterruptedException ignored) {}
            audioThread = null;
        }
        releaseTrack();
        releaseWake();
        unregisterNoisy();
        abandonFocus();
        timerRemainMs = -1;
        cueWindow = false;
        stopForeground(true);
        stopSelf();
    }

    private void startThread() {
        runningThread = true;
        audioThread = new Thread(this::audioLoop, "sleep-audio");
        audioThread.start();
    }

    private void audioLoop() {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO);
        int min = AudioTrack.getMinBufferSize(
                Synth.SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT);
        int bufBytes = Math.max(min, Synth.SAMPLE_RATE / 2);
        AudioTrack t = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build())
                .setAudioFormat(new AudioFormat.Builder()
                        .setSampleRate(Synth.SAMPLE_RATE)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build())
                .setBufferSizeInBytes(bufBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build();
        track = t;
        try { t.play(); } catch (Exception e) { runningThread = false; }

        final int frames = 1024;
        short[] buf = new short[frames * 2];
        long lastNotif = 0;
        while (runningThread) {
            if (state == STATE_PAUSED) {
                try { Thread.sleep(40); } catch (InterruptedException ignored) {}
                continue;
            }
            if (state != STATE_PLAYING) break;

            tickClocks();
            applyMix();
            updateTimerAndCues();

            synth.render(buf, frames);
            int written = 0;
            while (written < buf.length && runningThread && state == STATE_PLAYING) {
                int n = t.write(buf, written, buf.length - written);
                if (n < 0) { runningThread = false; break; }
                written += n;
            }

            long now = SystemClock.elapsedRealtime();
            if (now - lastNotif > 15000) {
                lastNotif = now;
                updateNotification();
            }
            if (timerRemainMs == 0) {
                // Fade finished.
                runningThread = false;
                break;
            }
        }
        boolean endedByTimer = timerRemainMs == 0;
        releaseTrack();
        if (endedByTimer || state != STATE_IDLE) {
            state = STATE_IDLE;
            releaseWake();
            unregisterNoisy();
            abandonFocus();
            stopForeground(true);
            stopSelf();
        }
    }

    private synchronized void tickClocks() {
        long now = SystemClock.elapsedRealtime();
        if (state == STATE_PLAYING) {
            long dt = now - lastTickElapsed;
            if (dt > 0 && dt < 5000) playedMs += dt;
        }
        lastTickElapsed = now;
    }

    private void applyMix() {
        synth.toneMode = toneMode;
        synth.beatHz = beatHz;
        synth.carrierHz = carrierHz;
        synth.toneLevel = toneLevel;
        synth.noiseMode = noiseMode;
        synth.noiseLevel = noiseLevel;
        synth.master = master * duck;
        synth.cueLevel = cueLevel;
    }

    private void updateTimerAndCues() {
        float fade = 1f;
        if (timerMinutes > 0) {
            long total = timerMinutes * 60_000L;
            long remain = total - playedMs;
            if (remain < 0) remain = 0;
            long fadeLen = Math.min(120_000L, Math.max(15_000L, total / 5));
            if (remain <= fadeLen) {
                fade = fadeLen == 0 ? 0f : (float) remain / (float) fadeLen;
            }
            timerRemainMs = remain;
        } else {
            timerRemainMs = -1;
        }
        synth.fade = fade;

        boolean cue = false;
        if (lucidEnabled) {
            long wall = SystemClock.elapsedRealtime() - sessionStartElapsed;
            cue = inCueWindow(wall);
        }
        if (cue && !cueWindow) synth.resetCueClock();
        cueWindow = cue;
        synth.cueActive = cue;
    }

    private boolean inCueWindow(long wallMs) {
        final long window = 45_000L;
        if (lucidSchedule == 1) {
            long at = lucidCustomMinutes * 60_000L;
            return wallMs >= at && wallMs < at + window;
        }
        long[] marks = new long[] {
                (long) (4.5 * 3600_000L),
                (long) (6.0 * 3600_000L),
                (long) (7.5 * 3600_000L)
        };
        for (long at : marks) {
            if (wallMs >= at && wallMs < at + window) return true;
        }
        return false;
    }

    public long timerRemainingMs() {
        if (timerMinutes <= 0) return -1;
        if (state == STATE_IDLE) return timerMinutes * 60_000L;
        long remain = timerMinutes * 60_000L - playedMs;
        return Math.max(0, remain);
    }

    public long sessionWallMs() {
        if (state == STATE_IDLE || sessionStartElapsed == 0) return 0;
        return SystemClock.elapsedRealtime() - sessionStartElapsed;
    }

    public boolean isCueWindow() { return cueWindow; }

    public String nextCueLabel() {
        if (!lucidEnabled) return "Lucid cues off";
        long wall = sessionWallMs();
        if (lucidSchedule == 1) {
            long at = lucidCustomMinutes * 60_000L;
            if (wall < at) return "Cue in " + formatDur(at - wall);
            if (wall < at + 45_000L) return "Cue playing";
            return "Cue window passed";
        }
        long[] marks = new long[] {
                (long) (4.5 * 3600_000L),
                (long) (6.0 * 3600_000L),
                (long) (7.5 * 3600_000L)
        };
        String[] names = new String[] {"4.5 h", "6 h", "7.5 h"};
        for (int i = 0; i < marks.length; i++) {
            if (wall < marks[i]) return "Next cue (" + names[i] + ") in " + formatDur(marks[i] - wall);
            if (wall < marks[i] + 45_000L) return "Cue playing (" + names[i] + ")";
        }
        return "All REM cue windows passed";
    }

    public static String formatDur(long ms) {
        if (ms < 0) ms = 0;
        long s = ms / 1000;
        long h = s / 3600;
        long m = (s % 3600) / 60;
        long sec = s % 60;
        if (h > 0) return h + ":" + pad(m) + ":" + pad(sec);
        return m + ":" + pad(sec);
    }

    private static String pad(long v) {
        return v < 10 ? "0" + v : Long.toString(v);
    }

    private void startForegroundNow() {
        Notification n = buildNotification();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(NOTIF_ID, n);
        }
    }

    private void updateNotification() {
        if (state == STATE_IDLE) return;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        nm.notify(NOTIF_ID, buildNotification());
        updateSession();
    }

    private Notification buildNotification() {
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent content = PendingIntent.getActivity(this, 0, open, pendingFlags());

        boolean playing = state == STATE_PLAYING;
        PendingIntent toggle = servicePending(playing ? ACTION_PAUSE : ACTION_RESUME, 1);
        PendingIntent stop = servicePending(ACTION_STOP, 2);

        String text;
        if (timerMinutes > 0) {
            text = presetName + " · " + formatDur(timerRemainingMs()) + " left";
        } else {
            text = presetName + " · until stopped";
        }
        if (!playing) text = "Paused · " + text;
        if (cueWindow) text = text + " · lucid cue";

        Notification.Builder b = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_moon)
                .setContentTitle("Sleep Dream")
                .setContentText(text)
                .setContentIntent(content)
                .setOngoing(playing)
                .setOnlyAlertOnce(true)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setCategory(Notification.CATEGORY_TRANSPORT)
                .addAction(new Notification.Action.Builder(
                        playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                        playing ? "Pause" : "Resume",
                        toggle).build())
                .addAction(new Notification.Action.Builder(
                        android.R.drawable.ic_menu_close_clear_cancel,
                        "Stop",
                        stop).build())
                .setStyle(new Notification.MediaStyle()
                        .setMediaSession(session.getSessionToken())
                        .setShowActionsInCompactView(0, 1));
        return b.build();
    }

    private void updateSession() {
        int ps = state == STATE_PLAYING ? PlaybackState.STATE_PLAYING
                : state == STATE_PAUSED ? PlaybackState.STATE_PAUSED
                : PlaybackState.STATE_STOPPED;
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                        | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_STOP)
                .setState(ps, playedMs, 1f)
                .build());
        session.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, "Sleep Dream")
                .putString(MediaMetadata.METADATA_KEY_ARTIST, presetName)
                .build());
    }

    private PendingIntent servicePending(String action, int req) {
        Intent i = new Intent(this, PlaybackService.class).setAction(action);
        return PendingIntent.getService(this, req, i, pendingFlags());
    }

    private static int pendingFlags() {
        return PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
    }

    private void createChannel() {
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Sleep playback", NotificationManager.IMPORTANCE_LOW);
        ch.setDescription("Playback controls while sleep audio is running");
        ch.setSound(null, null);
        ch.enableVibration(false);
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        nm.createNotificationChannel(ch);
    }

    private void acquireWake() {
        if (wakeLock == null) {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sleepdream:audio");
            wakeLock.setReferenceCounted(false);
        }
        if (!wakeLock.isHeld()) wakeLock.acquire();
    }

    private void releaseWake() {
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
    }

    private void registerNoisy() {
        if (noisyRegistered) return;
        IntentFilter f = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(noisy, f, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(noisy, f);
        }
        noisyRegistered = true;
    }

    private void unregisterNoisy() {
        if (!noisyRegistered) return;
        try { unregisterReceiver(noisy); } catch (Exception ignored) {}
        noisyRegistered = false;
    }

    private boolean requestFocus() {
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build();
        focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener(focusListener)
                .build();
        int r = audioManager.requestAudioFocus(focusRequest);
        return r == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
    }

    private void abandonFocus() {
        if (focusRequest != null) {
            audioManager.abandonAudioFocusRequest(focusRequest);
            focusRequest = null;
        }
    }

    private void releaseTrack() {
        AudioTrack t = track;
        track = null;
        if (t != null) {
            try { t.pause(); } catch (Exception ignored) {}
            try { t.flush(); } catch (Exception ignored) {}
            try { t.release(); } catch (Exception ignored) {}
        }
    }
}
