package app.walk.japanese;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;

/* Loud cues on the alarm stream: they mix over YouTube or music (which ducks briefly) and play with the screen off. */
final class Sound {
    private static final int SR = 22050;
    private static final AudioAttributes ATTR = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build();
    private static final Handler H = new Handler(Looper.getMainLooper());
    private static short[] slow, fast, tick, finish;

    private static void tone(short[] b, double t, double f, double d) {
        int s = (int) (t * SR), m = (int) (d * SR), ramp = SR / 200;
        for (int i = 0; i < m && s + i < b.length; i++) {
            double x = 2 * Math.PI * f * i / SR;
            double e = Math.min(1, Math.min(i / (double) ramp, (m - i) / (double) ramp));
            double y = Math.sin(x) + .35 * Math.sin(3 * x) + .15 * Math.sin(5 * x);
            y = Math.max(-1, Math.min(1, y * 1.4));
            b[s + i] = (short) (32000 * e * y);
        }
    }

    private static synchronized void init() {
        if (slow != null) return;
        slow = new short[(int) (3.0 * SR)];
        for (int i = 0; i < 4; i++) tone(slow, i * .72, 620, .5);
        fast = new short[(int) (3.4 * SR)];
        for (int g = 0; g < 2; g++) for (int i = 0; i < 5; i++) tone(fast, g * 1.8 + i * .3, 1250, .2);
        tick = new short[(int) (.2 * SR)];
        tone(tick, 0, 1000, .14);
        finish = new short[(int) (3.0 * SR)];
        double[] fr = {880, 1100, 1320, 1760};
        for (int i = 0; i < 4; i++) tone(finish, i * .45, fr[i], i == 3 ? 1.2 : .4);
    }

    static void cue(Context ctx, int kind, boolean vib) {
        init();
        short[] pcm = kind == Engine.SLOW ? slow : kind == Engine.FAST ? fast : kind == Engine.TICK ? tick : finish;
        play(ctx, pcm, kind != Engine.TICK);
        if (vib && kind != Engine.TICK) vibrate(ctx, kind);
    }

    private static void play(Context ctx, short[] pcm, boolean duck) {
        try {
            AudioManager am = ctx.getSystemService(AudioManager.class);
            AudioFocusRequest fr = null;
            if (duck && Build.VERSION.SDK_INT >= 26) {
                fr = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                        .setAudioAttributes(ATTR).build();
                am.requestAudioFocus(fr);
            }
            AudioTrack t = new AudioTrack.Builder()
                    .setAudioAttributes(ATTR)
                    .setAudioFormat(new AudioFormat.Builder().setSampleRate(SR)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setBufferSizeInBytes(pcm.length * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build();
            t.write(pcm, 0, pcm.length);
            t.play();
            final AudioFocusRequest f = fr;
            H.postDelayed(() -> {
                try { t.stop(); } catch (Exception ignored) {}
                t.release();
                if (f != null) am.abandonAudioFocusRequest(f);
            }, pcm.length * 1000L / SR + 300);
        } catch (Exception ignored) {}
    }

    @SuppressWarnings("deprecation")
    private static void vibrate(Context ctx, int kind) {
        try {
            Vibrator v = ctx.getSystemService(Vibrator.class);
            if (v == null || !v.hasVibrator()) return;
            long[] w = kind == Engine.FAST ? new long[]{0, 500, 150, 500, 150, 500, 150, 500}
                    : kind == Engine.SLOW ? new long[]{0, 900, 200, 900}
                    : new long[]{0, 300, 150, 300, 150, 1000};
            v.vibrate(VibrationEffect.createWaveform(w, -1), ATTR);
        } catch (Exception ignored) {}
    }
}
