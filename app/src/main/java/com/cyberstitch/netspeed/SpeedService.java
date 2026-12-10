package com.cyberstitch.netspeed;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.app.usage.NetworkStats;
import android.app.usage.NetworkStatsManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.net.ConnectivityManager;
import android.net.TrafficStats;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import androidx.core.app.NotificationCompat;
import androidx.core.graphics.drawable.IconCompat;

import java.util.Calendar;
import java.util.Locale;

public class SpeedService extends Service {
    private static final String CHANNEL_ID = "net_speed_channel";
    private static final int NOTIF_ID = 101;

    private Handler handler;
    private long lastRxBytes = 0;
    private long lastTxBytes = 0;
    private int tickCount = 0;
    private String cachedUsageSummary = "Today: Mobile 0 MB | Wi-Fi 0 MB";

    private final Runnable speedRunnable = new Runnable() {
        @Override
        public void run() {
            long currentRx = TrafficStats.getTotalRxBytes();
            long currentTx = TrafficStats.getTotalTxBytes();

            long rxSpeed = Math.max(0, currentRx - lastRxBytes);
            long txSpeed = Math.max(0, currentTx - lastTxBytes);
            long totalSpeed = rxSpeed + txSpeed;

            lastRxBytes = currentRx;
            lastTxBytes = currentTx;

            if (tickCount % 5 == 0) {
                updateSystemUsageCache();
            }
            tickCount++;

            updateNotification(totalSpeed, rxSpeed, txSpeed);
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
        lastRxBytes = TrafficStats.getTotalRxBytes();
        lastTxBytes = TrafficStats.getTotalTxBytes();
        handler = new Handler(Looper.getMainLooper());
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        updateSystemUsageCache();
        startForeground(NOTIF_ID, buildNotification(0, 0, 0));
        handler.removeCallbacks(speedRunnable);
        handler.post(speedRunnable);
        return START_STICKY;
    }

    private void updateSystemUsageCache() {
        try {
            NetworkStatsManager nsm = (NetworkStatsManager) getSystemService(Context.NETWORK_STATS_SERVICE);
            long startOfDay = getStartOfDayMillis();
            long now = System.currentTimeMillis();

            long mobileBytes = getNetworkBytes(nsm, ConnectivityManager.TYPE_MOBILE, startOfDay, now);
            long wifiBytes = getNetworkBytes(nsm, ConnectivityManager.TYPE_WIFI, startOfDay, now);

            cachedUsageSummary = "Today — Mobile: " + formatBytes(mobileBytes) + " | Wi-Fi: " + formatBytes(wifiBytes);
        } catch (Exception e) {
            cachedUsageSummary = "Grant Usage Access in app for real data stats";
        }
    }

    public static long getNetworkBytes(NetworkStatsManager nsm, int networkType, long startTime, long endTime) {
        try {
            NetworkStats.Bucket bucket = nsm.querySummaryForDevice(networkType, null, startTime, endTime);
            if (bucket != null) {
                return bucket.getRxBytes() + bucket.getTxBytes();
            }
        } catch (Exception ignored) {
        }
        return 0;
    }

    public static long getStartOfDayMillis() {
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        return cal.getTimeInMillis();
    }

    public static long getStartOfMonthMillis() {
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.DAY_OF_MONTH, 1);
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        return cal.getTimeInMillis();
    }

    private void updateNotification(long totalSpeed, long rxSpeed, long txSpeed) {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(NOTIF_ID, buildNotification(totalSpeed, rxSpeed, txSpeed));
        }
    }

    private Notification buildNotification(long totalSpeed, long rxSpeed, long txSpeed) {
        Intent openApp = new Intent(this, MainActivity.class);
        PendingIntent pendingIntent = PendingIntent.getActivity(
                this, 0, openApp, PendingIntent.FLAG_IMMUTABLE);

        String[] parts = formatSpeedParts(totalSpeed);
        Bitmap speedBitmap = createSpeedBitmap(parts[0], parts[1]);

        String title = "Speed: " + parts[0] + " " + parts[1] +
                "  (↓ " + formatSpeedInline(rxSpeed) + "  ↑ " + formatSpeedInline(txSpeed) + ")";

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(IconCompat.createWithBitmap(speedBitmap))
                .setContentTitle(title)
                .setContentText(cachedUsageSummary)
                .setContentIntent(pendingIntent)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .build();
    }

    // Thick, Extra-Bold & Large Status Bar Icon Bitmap
    private Bitmap createSpeedBitmap(String valueText, String unitText) {
        int size = 96;
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);

        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.WHITE);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        paint.setFakeBoldText(true);
        paint.setStyle(Paint.Style.FILL_AND_STROKE);

        // Top Speed Number (auto-adjusts size if 3+ digits so it never clips)
        float valueSize = valueText.length() <= 2 ? 56f : (valueText.length() == 3 ? 48f : 40f);
        paint.setTextSize(valueSize);
        paint.setStrokeWidth(2.4f);
        canvas.drawText(valueText, size / 2f, 50f, paint);

        // Bottom Unit (KB/s, MB/s, B/s)
        paint.setTextSize(31f);
        paint.setStrokeWidth(1.6f);
        canvas.drawText(unitText, size / 2f, 88f, paint);

        return bitmap;
    }

    public static String[] formatSpeedParts(long bytesPerSec) {
        if (bytesPerSec < 1024) {
            return new String[]{String.valueOf(bytesPerSec), "B/s"};
        } else if (bytesPerSec < 1024 * 1024) {
            long kb = bytesPerSec / 1024;
            return new String[]{String.valueOf(kb), "KB/s"};
        } else {
            double mb = bytesPerSec / (1024.0 * 1024.0);
            String val = mb >= 10 ? String.format(Locale.US, "%.0f", mb) : String.format(Locale.US, "%.1f", mb);
            return new String[]{val, "MB/s"};
        }
    }

    public static String formatSpeedInline(long bytesPerSec) {
        String[] p = formatSpeedParts(bytesPerSec);
        return p[0] + " " + p[1];
    }

    public static String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb);
        double mb = kb / 1024.0;
        if (mb < 1024) return String.format(Locale.US, "%.2f MB", mb);
        double gb = mb / 1024.0;
        return String.format(Locale.US, "%.2f GB", gb);
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    "Live Network Speed",
                    NotificationManager.IMPORTANCE_LOW
            );
            channel.setDescription("Shows real-time internet speed in status bar");
            channel.setShowBadge(false);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(channel);
        }
    }

    @Override
    public void onDestroy() {
        if (handler != null) handler.removeCallbacks(speedRunnable);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}