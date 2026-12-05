package com.example.cn.core;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import com.example.cn.MainActivity;
import com.example.cn.R;
import com.example.cn.data.RunRecord;

/**
 * Keeps the process alive while a crawl is in flight.
 *
 * <p>The engine itself runs on a plain thread owned by {@link RunService}; this service only
 * exists so the OS does not freeze/kill the process when the user switches apps or turns the
 * screen off mid-crawl. It shows one low-priority ongoing notification with live progress and
 * stops itself as soon as the run reports back.</p>
 */
public final class CrawlService extends Service implements RunService.Observer {

    public static final String CHANNEL_ID = "crawl_runs";

    private static boolean active;

    public static void start(Context ctx) {
        Intent i = new Intent(ctx, CrawlService.class);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(i);
            } else {
                ctx.startService(i);
            }
        } catch (Throwable t) {
            RunLog.warn("service", "foreground service refused: " + t.getMessage());
        }
    }

    public static void stop(Context ctx) {
        try {
            ctx.stopService(new Intent(ctx, CrawlService.class));
        } catch (Throwable ignored) {
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // never sticky: the run itself lives in RunService and cannot be resumed
        return START_NOT_STICKY;
    }

    public static boolean isActive() {
        return active;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        active = true;
        createChannel();
        startForegroundInternal("crawl starting", 0);
        RunService.get().observe(this);
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null || nm.getNotificationChannel(CHANNEL_ID) != null) {
            return;
        }
        NotificationChannel ch = new NotificationChannel(CHANNEL_ID,
                getString(R.string.chan_runs_name), NotificationManager.IMPORTANCE_LOW);
        ch.setDescription(getString(R.string.chan_runs_desc));
        ch.setShowBadge(false);
        ch.enableVibration(false);
        nm.createNotificationChannel(ch);
    }

    private Notification build(String text, int progress, boolean indeterminate) {
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        NotificationCompat.Builder b = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_bolt)
                .setContentTitle("SIGNAL/DECK · crawl running")
                .setContentText(text)
                .setContentIntent(pi)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS);
        if (progress <= 0) {
            b.setProgress(0, 0, true);
        } else {
            b.setProgress(100, Math.min(100, progress), false);
        }
        return b.build();
    }

    private void startForegroundInternal(String text, int progress) {
        Notification n = build(text, progress, progress <= 0);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(41, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                startForeground(41, n);
            }
        } catch (Throwable t) {
            RunLog.warn("service", "startForeground failed: " + t.getMessage());
        }
    }

    private void update(String text, int progress) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(41, build(text, progress, progress <= 0));
        }
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onStarted(com.example.cn.crawler.Graph graph, RunRecord record) {
        update((graph == null ? "pipeline" : graph.name) + " · engine attached", 0);
    }

    @Override
    public void onProgress(int done, int total, String message, int rows, int pages) {
        int percent = total == 0 ? 0 : (int) (100f * done / total);
        update("node " + done + "/" + total + " · rows=" + rows + " · pages=" + pages, percent);
    }

    @Override
    public void onFinished(RunRecord record) {
        if (record != null) {
            RunLog.debug("service", "run " + record.id + " finished, foreground released");
        }
        stopSelf();
    }

    @Override
    public void onAborted() {
        RunLog.warn("service", "crawl aborted, service shutting down");
    }

    @Override
    public void onDestroy() {
        RunService.get().unobserve(this);
        active = false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } else {
            stopForeground(true);
        }
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.cancel(41);
        }
        RunLog.debug("service", "crawl service stopped");
        super.onDestroy();
    }
}
