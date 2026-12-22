package com.floatmon.monitor;

import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.widget.Toast;

public final class FloatTileService extends TileService {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private long lastClickMs;

    @Override
    public void onStartListening() {
        super.onStartListening();
        updateTile();
    }

    @Override
    public void onClick() {
        super.onClick();
        long now = SystemClock.uptimeMillis();
        if (now - lastClickMs < 700) return;
        lastClickMs = now;
        boolean running = OverlayService.isRunning();
        if (running) {
            OverlayService.stop(this);
            handler.postDelayed(this::updateTile, 400);
            return;
        }

        if (Prefs.execMode(this) == null || !Settings.canDrawOverlays(this)) {
            openApp();
            return;
        }

        if (Prefs.MODE_SHIZUKU.equals(Prefs.execMode(this))
                && (!ShizukuShell.isBinderAlive() || !ShizukuShell.hasPermission())) {
            Toast.makeText(this, "请先在负载监视器里连接 Shizuku", Toast.LENGTH_SHORT).show();
            openApp();
            return;
        }

        OverlayService.start(this);
        // onCreate sets the running flag; refresh after the service starts.
        updateTile();
        handler.postDelayed(this::updateTile, 700);
    }

    private void updateTile() {
        Tile tile = getQsTile();
        if (tile == null) return;
        boolean running = OverlayService.isRunning();
        tile.setState(running ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        if (Build.VERSION.SDK_INT >= 29) {
            String hint;
            if (Prefs.execMode(this) == null) hint = "首次使用请打开负载监视器";
            else hint = running ? "运行中，点按停止" : "点按启动";
            tile.setSubtitle(hint);
            tile.setLabel(getString(R.string.app_name));
        }
        try {
            tile.updateTile();
        } catch (Throwable ignored) {
        }
    }

    private void openApp() {
        Intent intent = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                PendingIntent pending = PendingIntent.getActivity(this, 0, intent,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                startActivityAndCollapse(pending);
            } else {
                startActivityAndCollapse(intent);
            }
        } catch (Throwable t) {
            try {
                startActivity(intent);
            } catch (Throwable ignored) {
            }
        }
    }

    public static void refresh(android.content.Context context) {
        try {
            TileService.requestListeningState(context,
                    new ComponentName(context, FloatTileService.class));
        } catch (Throwable ignored) {
        }
    }
}
