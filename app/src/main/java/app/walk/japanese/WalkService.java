package app.walk.japanese;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

/* Runs the timer itself, so it keeps going with the screen locked or another app playing sound. */
public class WalkService extends Service {
    static final String SYNC = "sync", PAUSE = "pause", RESUME = "resume", STOP = "stop", WAKE = "wake";
    private static final String CH = "walk2";
    private static final int NID = 1;
    private final Handler h = new Handler(Looper.getMainLooper());
    private PowerManager.WakeLock lock;
    private int shownIdx = -2;
    private boolean shownRun;

    private final Runnable loop = new Runnable() {
        @Override public void run() {
            pump(WalkService.this);
            Engine en = Engine.I;
            if (en.running) {
                if (en.phaseIdx() != shownIdx || !shownRun) notifyState();
                h.postDelayed(this, 100);
            } else after();
        }
    };

    static void pump(Context ctx) {
        Engine en = Engine.I;
        int c;
        while ((c = en.check(ctx)) != Engine.NONE) Sound.cue(ctx, c, en.vib);
        if (en.running) schedule(ctx);
    }

    /* Backup wake-up through AlarmManager in case the system holds back the loop. */
    static void schedule(Context ctx) {
        try {
            Engine en = Engine.I;
            long at = SystemClock.elapsedRealtime() + Math.max(200, en.nextEvent() - en.elapsed());
            AlarmManager am = ctx.getSystemService(AlarmManager.class);
            PendingIntent pi = PendingIntent.getBroadcast(ctx, 7, new Intent(ctx, AlarmReceiver.class),
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms())
                am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi);
            else am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi);
        } catch (Exception ignored) {}
    }

    static void cancelAlarm(Context ctx) {
        try {
            ctx.getSystemService(AlarmManager.class).cancel(PendingIntent.getBroadcast(ctx, 7,
                    new Intent(ctx, AlarmReceiver.class), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        } catch (Exception ignored) {}
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String a = intent != null && intent.getAction() != null ? intent.getAction() : SYNC;
        Engine en = Engine.I;
        if (PAUSE.equals(a)) en.pause();
        else if (RESUME.equals(a)) en.start();
        else if (STOP.equals(a)) en.reset();
        foreground();
        if (en.running) {
            if (lock == null) {
                lock = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "walk:session");
                lock.setReferenceCounted(false);
            }
            lock.acquire((en.total + 300) * 1000L);
            h.removeCallbacks(loop);
            h.post(loop);
        } else after();
        return START_NOT_STICKY;
    }

    private void after() {
        h.removeCallbacks(loop);
        cancelAlarm(this);
        if (lock != null && lock.isHeld()) lock.release();
        Engine en = Engine.I;
        if (en.finished) {
            notifyState();
            stopForeground(STOP_FOREGROUND_DETACH);
            stopSelf();
        } else if (!en.running && en.base == 0) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
        } else notifyState();
    }

    private void foreground() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm.getNotificationChannel(CH) == null) {
            NotificationChannel c = new NotificationChannel(CH, "جلسة المشي", NotificationManager.IMPORTANCE_LOW);
            c.setShowBadge(false);
            c.setSound(null, null);
            nm.createNotificationChannel(c);
        }
        Notification n = build();
        if (Build.VERSION.SDK_INT >= 29) startForeground(NID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        else startForeground(NID, n);
        shownIdx = Engine.I.phaseIdx();
        shownRun = Engine.I.running;
    }

    private void notifyState() {
        getSystemService(NotificationManager.class).notify(NID, build());
        shownIdx = Engine.I.phaseIdx();
        shownRun = Engine.I.running;
    }

    private PendingIntent act(String a, int code) {
        return PendingIntent.getService(this, code, new Intent(this, WalkService.class).setAction(a),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private Notification build() {
        Engine en = Engine.I;
        Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b = new Notification.Builder(this, CH)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentIntent(pi)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_WORKOUT);
        if (en.finished) {
            return b.setContentTitle("أحسنت! انتهت الجلسة").setContentText("أكملت " + en.total / 60 + " دقيقة")
                    .setAutoCancel(true).build();
        }
        long e = en.elapsed();
        int i = en.idx(e);
        String name = en.isFast[i] ? "مشي سريع" : "مشي بطيء";
        String info = "المرحلة " + (i + 1) + " من " + en.starts.length;
        b.setOngoing(true).setContentTitle(name).setContentText(info);
        if (en.running) {
            b.setUsesChronometer(true).setShowWhen(true).setWhen(System.currentTimeMillis() + (en.end(i) - e));
            if (Build.VERSION.SDK_INT >= 24) b.setChronometerCountDown(true);
            b.addAction(new Notification.Action.Builder(null, "إيقاف مؤقت", act(PAUSE, 1)).build());
        } else {
            b.setContentTitle(name + " · متوقف مؤقتاً").setShowWhen(false);
            b.addAction(new Notification.Action.Builder(null, "استمرار", act(RESUME, 2)).build());
        }
        b.addAction(new Notification.Action.Builder(null, "إنهاء", act(STOP, 3)).build());
        return b.build();
    }

    @Override
    public void onDestroy() {
        h.removeCallbacks(loop);
        cancelAlarm(this);
        if (lock != null && lock.isHeld()) lock.release();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
