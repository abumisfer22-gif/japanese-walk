package app.walk.japanese;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;

import java.util.ArrayList;

/* Timer state shared by the screen, the service and the alarm receiver. All times in ms. */
public final class Engine {
    public static final Engine I = new Engine();

    public static final int NONE = 0, SLOW = 1, FAST = 2, TICK = 3, FINISH = 4;

    int slow = 180, fast = 180, total = 1800; // seconds
    boolean tick = true, vib = true;
    boolean running = false, finished = false;
    long base = 0, startRT = 0;
    int lastIdx = -1, tickMark = -1;
    long[] starts = new long[0];
    boolean[] isFast = new boolean[0];

    private Engine() { build(); }

    synchronized void build() {
        ArrayList<Long> s = new ArrayList<>();
        ArrayList<Boolean> f = new ArrayList<>();
        long t = 0, tot = total * 1000L;
        int k = 0;
        while (t < tot) {
            s.add(t);
            f.add(k % 2 == 1);
            t += (k % 2 == 0 ? slow : fast) * 1000L;
            k++;
        }
        starts = new long[s.size()];
        isFast = new boolean[s.size()];
        for (int i = 0; i < starts.length; i++) { starts[i] = s.get(i); isFast[i] = f.get(i); }
    }

    long totalMs() { return total * 1000L; }

    synchronized long elapsed() {
        long e = running ? base + (SystemClock.elapsedRealtime() - startRT) : base;
        return Math.min(e, totalMs());
    }

    int idx(long e) {
        for (int i = starts.length - 1; i >= 0; i--) if (e >= starts[i]) return i;
        return 0;
    }

    long end(int i) { return i + 1 < starts.length ? starts[i + 1] : totalMs(); }

    synchronized void config(int s, int f, int t, boolean tk, boolean v) {
        tick = tk;
        vib = v;
        if (running || base > 0) return;
        slow = Math.max(15, s);
        fast = Math.max(15, f);
        total = Math.max(60, t);
        build();
    }

    synchronized void start() {
        if (running) return;
        if (finished || base >= totalMs()) { base = 0; finished = false; }
        lastIdx = base == 0 ? -1 : idx(base);
        tickMark = -1;
        startRT = SystemClock.elapsedRealtime();
        running = true;
    }

    synchronized void pause() {
        if (!running) return;
        base = elapsed();
        running = false;
    }

    synchronized void skip() {
        long e = elapsed();
        int i = idx(e);
        base = i + 1 < starts.length ? starts[i + 1] : totalMs();
        startRT = SystemClock.elapsedRealtime();
    }

    synchronized void reset() {
        running = false;
        finished = false;
        base = 0;
        lastIdx = -1;
        tickMark = -1;
    }

    /* Returns the cue that is due now, at most one per call. */
    synchronized int check(Context ctx) {
        if (!running) return NONE;
        long e = elapsed();
        if (e >= totalMs()) {
            running = false;
            finished = true;
            base = totalMs();
            saveDone(ctx);
            return FINISH;
        }
        int i = idx(e);
        if (i != lastIdx) {
            lastIdx = i;
            tickMark = -1;
            return isFast[i] ? FAST : SLOW;
        }
        if (tick) {
            int sec = (int) Math.ceil((end(i) - e) / 1000.0);
            if (sec >= 1 && sec <= 3 && sec != tickMark) { tickMark = sec; return TICK; }
        }
        return NONE;
    }

    /* Elapsed time (ms) of the next moment something must sound. */
    synchronized long nextEvent() {
        long e = elapsed();
        long end = end(idx(e));
        if (tick && end - 3000 > e) return end - 3000;
        if (tick && end - e > 1000) return e + ((end - e) % 1000);
        return end;
    }

    synchronized String state() {
        return "{\"run\":" + running + ",\"fin\":" + finished + ",\"el\":" + elapsed()
                + ",\"slow\":" + slow + ",\"fast\":" + fast + ",\"total\":" + total
                + ",\"tick\":" + tick + ",\"vib\":" + vib + "}";
    }

    int phaseIdx() { return idx(elapsed()); }

    private void saveDone(Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences("walk", Context.MODE_PRIVATE);
        String d = p.getString("done", "");
        p.edit().putString("done", (d.isEmpty() ? "" : d + ",") + System.currentTimeMillis()).apply();
    }

    static String takeDone(Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences("walk", Context.MODE_PRIVATE);
        String d = p.getString("done", "");
        p.edit().remove("done").apply();
        return "[" + d + "]";
    }
}
