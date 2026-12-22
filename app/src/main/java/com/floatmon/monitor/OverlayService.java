package com.floatmon.monitor;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Toast;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class OverlayService extends Service {
    public static final String ACTION_STOP = "com.floatmon.monitor.STOP";
    public static final String ACTION_TOGGLE_TOUCH = "com.floatmon.monitor.TOGGLE_TOUCH";

    private static final String CHANNEL_ID = "load_monitor_hidden";
    private static final int NOTIFICATION_ID = 4102;

    private static volatile boolean running;

    private WindowManager windowManager;
    private StatsView view;
    private WindowManager.LayoutParams params;
    private Handler mainHandler;
    private SharedPreferences prefs;
    private SharedPreferences.OnSharedPreferenceChangeListener prefListener;

    private ShellExecutor shell;
    private DeviceProfile profile;
    private MetricsCollector collector;
    private ExecutorService backendExecutor;

    private int dragOriginX;
    private int dragOriginY;
    private int lastClusterCount = -1;
    private boolean destroyed;
    private boolean stopping;

    public static boolean isRunning() {
        return running;
    }

    public static void start(Context context) {
        Intent intent = new Intent(context, OverlayService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent);
        } else {
            context.startService(intent);
        }
    }

    public static void stop(Context context) {
        Intent intent = new Intent(context, OverlayService.class);
        intent.setAction(ACTION_STOP);
        try {
            context.startService(intent);
        } catch (Throwable t) {
            context.stopService(new Intent(context, OverlayService.class));
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        FloatTileService.refresh(this);
        mainHandler = new Handler(Looper.getMainLooper());
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        prefs = Prefs.get(this);

        createNotificationChannel();
        if (!startAsForeground()) {
            stopSelf();
            return;
        }

        if (!Settings.canDrawOverlays(this)) {
            toast("请先授予悬浮窗权限");
            stopSelf();
            return;
        }

        showOverlay();
        prefs.registerOnSharedPreferenceChangeListener(prefListener = (sp, key) -> {
            if (key == null) return;
            mainHandler.post(() -> onPreferenceChanged(key));
        });
        initBackend();
    }

    private boolean startAsForeground() {
        try {
            Notification n = buildNotification();
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(NOTIFICATION_ID, n);
            }
            return true;
        } catch (Throwable t) {
            toast("无法启动前台服务：" + t.getClass().getSimpleName());
            return false;
        }
    }

    private void showOverlay() {
        view = new StatsView(this);
        view.setScalePercent(Prefs.scalePct(this));
        view.setBackgroundOpacityPercent(Prefs.backgroundOpacityPct(this));
        view.setContentOpacityPercent(Prefs.contentOpacityPct(this));
        view.setGestureListener(new StatsView.GestureListener() {
            @Override
            public void onDragStart() {
                if (params != null) {
                    dragOriginX = params.x;
                    dragOriginY = params.y;
                }
            }

            @Override
            public void onDragBy(float dx, float dy) {
                if (params == null || view == null) return;
                Rect screen = screenRect();
                int maxX = Math.max(0, screen.width() - view.getWidth());
                int maxY = Math.max(0, screen.height() - topInset() - bottomInset() - view.getHeight());
                params.x = clamp(dragOriginX + Math.round(dx), 0, maxX);
                params.y = clamp(dragOriginY + Math.round(dy), 0, maxY);
                windowManager.updateViewLayout(view, params);
            }

            @Override
            public void onDragEnd() {
                if (params != null) Prefs.setPosition(OverlayService.this, params.x, params.y);
            }

            @Override
            public void onOpenSettings() {
                openSettings();
            }

            @Override
            public void onToggleCompact(boolean compact) {
                if (view == null || params == null) return;
                view.post(() -> {
                    if (destroyed || view == null || params == null) return;
                    windowManager.updateViewLayout(view, params);
                    clampToScreen();
                });
            }
        });

        int width = view.getDesiredWidthPx();
        params = new WindowManager.LayoutParams(
                width,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.LEFT;
        params.setTitle("Load Monitor overlay");
        params.windowAnimations = 0;
        if (Build.VERSION.SDK_INT >= 28) {
            params.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }

        int savedX = Prefs.positionX(this);
        int savedY = Prefs.positionY(this);
        params.x = savedX == Integer.MIN_VALUE ? dp(14) : savedX;
        params.y = savedY == Integer.MIN_VALUE ? dp(120) : savedY;

        applyTouchFlag();
        view.setAlpha(0f);
        view.setScaleX(0.92f);
        view.setScaleY(0.92f);
        try {
            windowManager.addView(view, params);
        } catch (Throwable t) {
            toast("无法显示悬浮窗：" + t.getMessage());
            stopSelf();
            return;
        }
        view.post(() -> {
            if (view == null) return;
            view.setPivotX(view.getWidth() / 2f);
            view.setPivotY(view.getHeight() / 2f);
            view.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(220)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator())
                    .start();
        });
        view.post(this::clampToScreen);
    }

    private void initBackend() {
        backendExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "loadmonitor-init");
            t.setDaemon(true);
            return t;
        });
        backendExecutor.execute(() -> {
            String mode = Prefs.execMode(OverlayService.this);
            final boolean shizukuMode = Prefs.MODE_SHIZUKU.equals(mode);
            final ShellExecutor sh = shizukuMode ? new ShizukuShell() : new RootShell();
            String id = sh.exec("id", 8000);
            final boolean ready;
            if (shizukuMode) {
                ready = id != null && id.contains("uid=")
                        && (id.contains("uid=2000") || id.contains("uid=0"));
            } else {
                ready = id != null && id.contains("uid=0");
            }
            DeviceProfile p = ready ? DeviceProfile.discover(sh) : new DeviceProfile();
            mainHandler.post(() -> {
                if (destroyed) {
                    if (sh instanceof RootShell) ((RootShell) sh).close();
                    return;
                }
                shell = sh;
                profile = p;
                if (!ready) {
                    MonitorSnapshot error = new MonitorSnapshot();
                    error.error = shizukuMode ? "Shizuku 未授权或未运行" : "ROOT 未授权";
                    error.timestampMs = System.currentTimeMillis();
                    if (view != null) view.setSnapshot(error);
                    return;
                }
                collector = new MetricsCollector(OverlayService.this, sh, p, this::onSnapshot);
                collector.start(Prefs.intervalMs(OverlayService.this));
            });
        });
    }

    private void onSnapshot(MonitorSnapshot snapshot) {
        mainHandler.post(() -> {
            if (destroyed || view == null) return;
            view.setSnapshot(snapshot);
            int count = Math.max(1, Math.min(3, snapshot.clusters.size()));
            if (count != lastClusterCount) {
                lastClusterCount = count;
                view.requestLayout();
                view.post(() -> {
                    if (!destroyed && view != null && params != null) {
                        windowManager.updateViewLayout(view, params);
                    }
                });
            }
        });
    }

    private void clampToScreen() {
        if (view == null || params == null) return;
        int width = view.getWidth() > 0 ? view.getWidth() : params.width;
        int height = view.getHeight();
        if (height <= 0) {
            view.postDelayed(this::clampToScreen, 80);
            return;
        }
        Rect screen = screenRect();
        int maxX = Math.max(0, screen.width() - width);
        int maxY = Math.max(0, screen.height() - topInset() - bottomInset() - height);
        params.x = clamp(params.x, 0, maxX);
        params.y = clamp(params.y, 0, maxY);
        windowManager.updateViewLayout(view, params);
    }

    private void onPreferenceChanged(String key) {
        if (view == null) return;
        switch (key) {
            case Prefs.KEY_INTERVAL_MS:
                if (collector != null) collector.setInterval(Prefs.intervalMs(this));
                break;
            case Prefs.KEY_DARK_MODE:
                view.setDark(Prefs.darkMode(this));
                break;
            case Prefs.KEY_SCALE:
                view.setScalePercent(Prefs.scalePct(this));
                if (params != null) {
                    params.width = view.getDesiredWidthPx();
                    windowManager.updateViewLayout(view, params);
                    view.post(this::clampToScreen);
                }
                break;
            case Prefs.KEY_BG_OPACITY:
                view.setBackgroundOpacityPercent(Prefs.backgroundOpacityPct(this));
                break;
            case Prefs.KEY_CONTENT_OPACITY:
                view.setContentOpacityPercent(Prefs.contentOpacityPct(this));
                break;
            case Prefs.KEY_OPACITY:
                view.setBackgroundOpacityPercent(Prefs.backgroundOpacityPct(this));
                view.setContentOpacityPercent(Prefs.contentOpacityPct(this));
                break;
            case Prefs.KEY_TOUCH_THROUGH:
                applyTouchFlag();
                updateNotification();
                break;
            default:
                break;
        }
    }

    private void applyTouchFlag() {
        if (params == null) return;
        int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
        if (Prefs.touchThrough(this)) {
            flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        }
        params.flags = flags;
        if (view != null) {
            try {
                windowManager.updateViewLayout(view, params);
            } catch (Throwable ignored) {
            }
        }
    }

    private void beginStop() {
        if (stopping || destroyed) return;
        stopping = true;
        // Stop sampling before tearing the window down.
        if (collector != null) {
            collector.stop();
            collector = null;
        }
        if (backendExecutor != null) {
            backendExecutor.shutdownNow();
            backendExecutor = null;
        }
        if (view != null && windowManager != null) {
            final View fading = view;
            view = null;
            try {
                windowManager.removeViewImmediate(fading);
            } catch (Throwable ignored) {
            }
        }
        stopSelf();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            beginStop();
            return START_NOT_STICKY;
        }
        if (intent != null && ACTION_TOGGLE_TOUCH.equals(intent.getAction())) {
            boolean next = !Prefs.touchThrough(this);
            Prefs.setTouchThrough(this, next);
            toast(next ? "触摸穿透已开启" : "触摸已恢复");
            return START_STICKY;
        }
        return START_STICKY;
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (mainHandler != null) mainHandler.postDelayed(this::clampToScreen, 120);
    }

    @Override
    public void onDestroy() {
        destroyed = true;
        running = false;
        FloatTileService.refresh(this);
        if (collector != null) {
            collector.stop();
            collector = null;
        }
        if (backendExecutor != null) {
            backendExecutor.shutdownNow();
            backendExecutor = null;
        }
        if (shell != null) {
            shell.close();
            shell = null;
        }
        if (prefs != null && prefListener != null) {
            prefs.unregisterOnSharedPreferenceChangeListener(prefListener);
            prefListener = null;
        }
        if (view != null && windowManager != null) {
            try {
                windowManager.removeViewImmediate(view);
            } catch (Throwable ignored) {
            }
            view = null;
        }
        stopForeground(STOP_FOREGROUND_REMOVE);
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.cancel(NOTIFICATION_ID);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void openSettings() {
        Intent i = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        try {
            startActivity(i);
        } catch (Throwable t) {
            toast("请打开负载监视器");
        }
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        // FGS requires a notification; a NONE channel keeps it out of the shade.
        NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "后台采样",
                NotificationManager.IMPORTANCE_NONE);
        ch.setDescription("负载监视器运行时的后台采样，不显示通知");
        ch.setShowBadge(false);
        ch.setLockscreenVisibility(Notification.VISIBILITY_SECRET);
        ch.setSound(null, null);
        ch.enableVibration(false);
        nm.createNotificationChannel(ch);
    }

    private Notification buildNotification() {
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            b = new Notification.Builder(this, CHANNEL_ID);
        } else {
            b = new Notification.Builder(this);
        }
        return b.setSmallIcon(R.drawable.ic_stat_loadmonitor)
                .setContentTitle("负载监视器")
                .setContentText("运行中")
                .setOngoing(false)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setVisibility(Notification.VISIBILITY_SECRET)
                .build();
    }

    private void updateNotification() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NOTIFICATION_ID, buildNotification());
        } catch (Throwable ignored) {
        }
    }

    private Rect screenRect() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                return new Rect(windowManager.getCurrentWindowMetrics().getBounds());
            } catch (Throwable ignored) {
            }
        }
        DisplayMetrics dm = new DisplayMetrics();
        windowManager.getDefaultDisplay().getRealMetrics(dm);
        return new Rect(0, 0, dm.widthPixels, dm.heightPixels);
    }

    private int topInset() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                return windowManager.getCurrentWindowMetrics().getWindowInsets()
                        .getInsets(android.view.WindowInsets.Type.statusBars()
                                | android.view.WindowInsets.Type.displayCutout()).top;
            } catch (Throwable ignored) {
            }
        }
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? getResources().getDimensionPixelSize(id) : dp(24);
    }

    private int bottomInset() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                return windowManager.getCurrentWindowMetrics().getWindowInsets()
                        .getInsets(android.view.WindowInsets.Type.navigationBars()).bottom;
            } catch (Throwable ignored) {
            }
        }
        int id = getResources().getIdentifier("navigation_bar_height", "dimen", "android");
        return id > 0 ? getResources().getDimensionPixelSize(id) : dp(24);
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static int clamp(int v, int min, int max) {
        if (max < min) return min;
        return Math.max(min, Math.min(max, v));
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }
}
