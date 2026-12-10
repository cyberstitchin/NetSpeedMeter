package com.cyberstitch.netspeed;

import android.Manifest;
import android.app.AppOpsManager;
import android.app.usage.NetworkStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.ConnectivityManager;
import android.net.TrafficStats;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity {

    private TextView tvStatus, tvLiveValue, tvLiveUnit, tvLiveDown, tvLiveUp;
    private TextView tvTodayMobile, tvTodayWifi, tvMonthMobile, tvMonthWifi;
    private LinearLayout llDailyHistory;
    private Button btnPermission;
    private ImageButton btnMenu;

    private Handler uiHandler;
    private ExecutorService bgExecutor;
    private long lastRx = 0, lastTx = 0;
    private int statsTick = 0;

    private static class DayUsage {
        final String dateLabel;
        final long mobileBytes;
        final long wifiBytes;
        final boolean isToday;

        DayUsage(String dateLabel, long mobileBytes, long wifiBytes, boolean isToday) {
            this.dateLabel = dateLabel;
            this.mobileBytes = mobileBytes;
            this.wifiBytes = wifiBytes;
            this.isToday = isToday;
        }
    }

    private final Runnable uiUpdater = new Runnable() {
        @Override
        public void run() {
            long rx = TrafficStats.getTotalRxBytes();
            long tx = TrafficStats.getTotalTxBytes();
            long rxSpeed = Math.max(0, rx - lastRx);
            long txSpeed = Math.max(0, tx - lastTx);
            lastRx = rx;
            lastTx = tx;

            String[] totalParts = SpeedService.formatSpeedParts(rxSpeed + txSpeed);
            tvLiveValue.setText(totalParts[0]);
            tvLiveUnit.setText(totalParts[1]);
            tvLiveDown.setText("↓ " + SpeedService.formatSpeedInline(rxSpeed));
            tvLiveUp.setText("↑ " + SpeedService.formatSpeedInline(txSpeed));

            if (statsTick % 3 == 0) {
                loadRealDataStats(statsTick % 15 == 0);
            }
            statsTick++;

            uiHandler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        // Seamless deep dark status bar & navigation bar
        getWindow().setStatusBarColor(Color.parseColor("#0A0E1A"));
        getWindow().setNavigationBarColor(Color.parseColor("#0A0E1A"));

        tvStatus = findViewById(R.id.tvStatus);
        tvLiveValue = findViewById(R.id.tvLiveValue);
        tvLiveUnit = findViewById(R.id.tvLiveUnit);
        tvLiveDown = findViewById(R.id.tvLiveDown);
        tvLiveUp = findViewById(R.id.tvLiveUp);
        tvTodayMobile = findViewById(R.id.tvTodayMobile);
        tvTodayWifi = findViewById(R.id.tvTodayWifi);
        tvMonthMobile = findViewById(R.id.tvMonthMobile);
        tvMonthWifi = findViewById(R.id.tvMonthWifi);
        llDailyHistory = findViewById(R.id.llDailyHistory);
        btnPermission = findViewById(R.id.btnPermission);
        btnMenu = findViewById(R.id.btnMenu);

        btnPermission.setOnClickListener(v ->
                startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)));

        btnMenu.setOnClickListener(this::showOverflowMenu);

        requestNotificationPermissionIfNeeded();
        startSpeedService();

        lastRx = TrafficStats.getTotalRxBytes();
        lastTx = TrafficStats.getTotalTxBytes();
        uiHandler = new Handler(Looper.getMainLooper());
        bgExecutor = Executors.newSingleThreadExecutor();
    }

    private void showOverflowMenu(View anchor) {
        PopupMenu popup = new PopupMenu(this, anchor);
        popup.getMenu().add(0, 1, 0, "Refresh Data Stats");
        popup.getMenu().add(0, 2, 1, "Usage Access Settings");
        popup.getMenu().add(0, 3, 2, "Battery Optimization");
        popup.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == 1) {
                statsTick = 0;
                loadRealDataStats(true);
                Toast.makeText(this, "Data stats refreshed", Toast.LENGTH_SHORT).show();
                return true;
            } else if (id == 2) {
                startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
                return true;
            } else if (id == 3) {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                return true;
            }
            return false;
        });
        popup.show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (hasUsageStatsPermission()) {
            btnPermission.setVisibility(View.GONE);
            tvStatus.setText("Live Syncing • Active");
        } else {
            btnPermission.setVisibility(View.VISIBLE);
            tvStatus.setText("Usage Permission Needed");
        }
        statsTick = 0;
        uiHandler.removeCallbacks(uiUpdater);
        uiHandler.post(uiUpdater);
    }

    @Override
    protected void onPause() {
        super.onPause();
        uiHandler.removeCallbacks(uiUpdater);
    }

    @Override
    protected void onDestroy() {
        if (bgExecutor != null) bgExecutor.shutdownNow();
        super.onDestroy();
    }

    private void loadRealDataStats(boolean includeDailyHistory) {
        if (!hasUsageStatsPermission()) return;

        bgExecutor.execute(() -> {
            NetworkStatsManager nsm = (NetworkStatsManager) getSystemService(Context.NETWORK_STATS_SERVICE);
            long now = System.currentTimeMillis();
            long todayStart = SpeedService.getStartOfDayMillis();
            long monthStart = SpeedService.getStartOfMonthMillis();

            long todayMobile = SpeedService.getNetworkBytes(nsm, ConnectivityManager.TYPE_MOBILE, todayStart, now);
            long todayWifi = SpeedService.getNetworkBytes(nsm, ConnectivityManager.TYPE_WIFI, todayStart, now);
            long monthMobile = SpeedService.getNetworkBytes(nsm, ConnectivityManager.TYPE_MOBILE, monthStart, now);
            long monthWifi = SpeedService.getNetworkBytes(nsm, ConnectivityManager.TYPE_WIFI, monthStart, now);

            List<DayUsage> historyList = null;
            if (includeDailyHistory) {
                historyList = fetchDailyHistory(nsm, now, 15);
            }

            final List<DayUsage> finalHistory = historyList;
            uiHandler.post(() -> {
                tvTodayMobile.setText(SpeedService.formatBytes(todayMobile));
                tvTodayWifi.setText(SpeedService.formatBytes(todayWifi));
                tvMonthMobile.setText(SpeedService.formatBytes(monthMobile));
                tvMonthWifi.setText(SpeedService.formatBytes(monthWifi));

                if (finalHistory != null) {
                    renderDailyHistory(finalHistory);
                }
            });
        });
    }

    private List<DayUsage> fetchDailyHistory(NetworkStatsManager nsm, long now, int daysCount) {
        List<DayUsage> list = new ArrayList<>();
        SimpleDateFormat shortFmt = new SimpleDateFormat("dd MMM", Locale.US);
        SimpleDateFormat fullFmt = new SimpleDateFormat("dd MMM yyyy", Locale.US);

        for (int i = 0; i < daysCount; i++) {
            Calendar cal = Calendar.getInstance();
            cal.add(Calendar.DAY_OF_YEAR, -i);
            cal.set(Calendar.HOUR_OF_DAY, 0);
            cal.set(Calendar.MINUTE, 0);
            cal.set(Calendar.SECOND, 0);
            cal.set(Calendar.MILLISECOND, 0);

            long dayStart = cal.getTimeInMillis();
            long dayEnd = (i == 0) ? now : (dayStart + 24L * 60 * 60 * 1000);

            long mobile = SpeedService.getNetworkBytes(nsm, ConnectivityManager.TYPE_MOBILE, dayStart, dayEnd);
            long wifi = SpeedService.getNetworkBytes(nsm, ConnectivityManager.TYPE_WIFI, dayStart, dayEnd);

            String label;
            if (i == 0) {
                label = "Today (" + shortFmt.format(cal.getTime()) + ")";
            } else if (i == 1) {
                label = "Yesterday (" + shortFmt.format(cal.getTime()) + ")";
            } else {
                label = fullFmt.format(cal.getTime());
            }

            list.add(new DayUsage(label, mobile, wifi, i == 0));
        }
        return list;
    }

    private void renderDailyHistory(List<DayUsage> list) {
        llDailyHistory.removeAllViews();
        int padV = dpToPx(11);
        int padH = dpToPx(10);

        for (int i = 0; i < list.size(); i++) {
            DayUsage item = list.get(i);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(padH, padV, padH, padV);

            TextView tvDate = new TextView(this);
            tvDate.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.25f));
            tvDate.setText(item.dateLabel);
            tvDate.setTextColor(item.isToday ? Color.parseColor("#2EE87A") : Color.parseColor("#CBD5E1"));
            tvDate.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            if (item.isToday) tvDate.setTypeface(null, Typeface.BOLD);

            TextView tvMob = new TextView(this);
            tvMob.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f));
            tvMob.setGravity(Gravity.END);
            tvMob.setText(SpeedService.formatBytes(item.mobileBytes));
            tvMob.setTextColor(Color.parseColor("#F8FAFC"));
            tvMob.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            if (item.isToday) tvMob.setTypeface(null, Typeface.BOLD);

            TextView tvWifi = new TextView(this);
            tvWifi.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f));
            tvWifi.setGravity(Gravity.END);
            tvWifi.setText(SpeedService.formatBytes(item.wifiBytes));
            tvWifi.setTextColor(Color.parseColor("#38BDF8"));
            tvWifi.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            if (item.isToday) tvWifi.setTypeface(null, Typeface.BOLD);

            row.addView(tvDate);
            row.addView(tvMob);
            row.addView(tvWifi);
            llDailyHistory.addView(row);

            if (i < list.size() - 1) {
                View divider = new View(this);
                divider.setLayoutParams(new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dpToPx(1)));
                divider.setBackgroundColor(Color.parseColor("#1B2538"));
                llDailyHistory.addView(divider);
            }
        }
    }

    private int dpToPx(int dp) {
        return Math.round(dp * getResources().getDisplayMetrics().density);
    }

    private boolean hasUsageStatsPermission() {
        AppOpsManager appOps = (AppOpsManager) getSystemService(Context.APP_OPS_SERVICE);
        int mode = appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(), getPackageName());
        return mode == AppOpsManager.MODE_ALLOWED;
    }

    private void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this,
                        new String[]{Manifest.permission.POST_NOTIFICATIONS}, 200);
            }
        }
    }

    private void startSpeedService() {
        Intent serviceIntent = new Intent(this, SpeedService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent);
        } else {
            startService(serviceIntent);
        }
    }
}