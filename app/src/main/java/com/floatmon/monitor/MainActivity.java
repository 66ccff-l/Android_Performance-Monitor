package com.floatmon.monitor;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.UiModeManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import rikka.shizuku.Shizuku;

public final class MainActivity extends Activity {
    private static final int REQ_SHIZUKU = 42;
    private static final String SHIZUKU_PACKAGE = "moe.shizuku.privileged.api";

    private TextView pillOverlay, subOverlay, pillRoot, subRoot;
    private TextView titleRoot;
    private View dotOverlay, dotRoot;
    private TextView btnStart, btnStop;
    private TextView sizeValue, bgOpacityValue, contentOpacityValue;
    private SeekBar seekSize, seekBgOpacity, seekContentOpacity;
    private Switch switchTouch, switchTheme;
    private TextView seg0, seg1, seg2, seg3;

    private final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "loadmonitor-main");
        t.setDaemon(true);
        return t;
    });

    private String mode;
    private int backendState;
    private boolean backendCheckRunning;
    private boolean pendingStart;
    private String backendHint = "";
    private boolean listenersAdded;
    private boolean firstModeDialogShown;

    private final Shizuku.OnRequestPermissionResultListener shizukuPermissionListener =
            (requestCode, grantResult) -> {
                if (requestCode != REQ_SHIZUKU) return;
                runOnUiThread(() -> {
                    backendState = 0;
                    checkBackend(true);
                });
            };

    private final Shizuku.OnBinderReceivedListener shizukuBinderListener = () -> runOnUiThread(() -> {
        if (Prefs.MODE_SHIZUKU.equals(mode) && backendState != 1 && !backendCheckRunning) {
            checkBackend(false);
        }
    });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        applyNightMode();
        setContentView(R.layout.activity_main);
        setupWindow();
        bindViews();
        setupSettings();
        setupActions();

        TextView version = findViewById(R.id.version);
        version.setText("v" + BuildConfig.VERSION_NAME);
        TextView footer = findViewById(R.id.footer_version);
        footer.setText("仅供本机性能调试 · v" + BuildConfig.VERSION_NAME);

        mode = Prefs.execMode(this);
        addShizukuListeners();
        refreshPermissions();
        refreshRunningState();

        if (mode == null) {
            btnStart.post(() -> showModeDialog(true));
        } else {
            checkBackend(false);
        }
    }

    private void applyNightMode() {
        if (Build.VERSION.SDK_INT < 31) return;
        boolean dark = Prefs.darkMode(this);
        int mask = Configuration.UI_MODE_NIGHT_MASK;
        int target = dark ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO;
        int current = getResources().getConfiguration().uiMode & mask;
        if (current == target) return;
        UiModeManager manager = (UiModeManager) getSystemService(UI_MODE_SERVICE);
        if (manager == null) return;
        manager.setApplicationNightMode(dark
                ? UiModeManager.MODE_NIGHT_YES : UiModeManager.MODE_NIGHT_NO);
    }

    private void setupWindow() {
        Window w = getWindow();
        w.setStatusBarColor(Color.TRANSPARENT);
        w.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 29) {
            w.setNavigationBarContrastEnforced(false);
        }
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            w.setAttributes(lp);
        }
        if (Build.VERSION.SDK_INT >= 30) {
            w.setDecorFitsSystemWindows(false);
        } else {
            w.getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }

        final View root = findViewById(R.id.root);
        final int baseStart = dp(22);
        final int baseEnd = dp(22);
        final int baseTop = dp(10);
        final int baseBottom = dp(28);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int left, top, right, bottom;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                left = bars.left;
                top = bars.top;
                right = bars.right;
                bottom = bars.bottom;
            } else {
                left = insets.getSystemWindowInsetLeft();
                top = insets.getSystemWindowInsetTop();
                right = insets.getSystemWindowInsetRight();
                bottom = insets.getSystemWindowInsetBottom();
            }
            v.setPadding(baseStart + left, baseTop + top, baseEnd + right, baseBottom + bottom);
            return insets;
        });
        root.requestApplyInsets();
    }

    private void bindViews() {
        pillOverlay = findViewById(R.id.pill_overlay);
        subOverlay = findViewById(R.id.sub_overlay);
        dotOverlay = findViewById(R.id.dot_overlay);
        pillRoot = findViewById(R.id.pill_root);
        subRoot = findViewById(R.id.sub_root);
        dotRoot = findViewById(R.id.dot_root);
        titleRoot = findViewById(R.id.title_root);
        btnStart = findViewById(R.id.btn_start);
        btnStop = findViewById(R.id.btn_stop);
        sizeValue = findViewById(R.id.size_value);
        bgOpacityValue = findViewById(R.id.bg_opacity_value);
        contentOpacityValue = findViewById(R.id.content_opacity_value);
        seekSize = findViewById(R.id.seek_size);
        seekBgOpacity = findViewById(R.id.seek_bg_opacity);
        seekContentOpacity = findViewById(R.id.seek_content_opacity);
        switchTouch = findViewById(R.id.switch_touch);
        switchTheme = findViewById(R.id.switch_theme);
        seg0 = findViewById(R.id.seg_0_5);
        seg1 = findViewById(R.id.seg_1);
        seg2 = findViewById(R.id.seg_2);
        seg3 = findViewById(R.id.seg_3);
    }

    private void setupSettings() {
        int scale = Prefs.scalePct(this);
        seekSize.setProgress(scale - 50);
        sizeValue.setText(scale + "%");
        seekSize.setOnSeekBarChangeListener(new SimpleSeekListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int pct = 50 + progress;
                sizeValue.setText(pct + "%");
                Prefs.setScalePct(MainActivity.this, pct);
            }
        });

        int bgOpacity = Prefs.backgroundOpacityPct(this);
        seekBgOpacity.setProgress(bgOpacity);
        bgOpacityValue.setText(bgOpacity + "%");
        seekBgOpacity.setOnSeekBarChangeListener(new SimpleSeekListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                bgOpacityValue.setText(progress + "%");
                Prefs.setBackgroundOpacityPct(MainActivity.this, progress);
            }
        });

        int contentOpacity = Prefs.contentOpacityPct(this);
        seekContentOpacity.setProgress(contentOpacity);
        contentOpacityValue.setText(contentOpacity + "%");
        seekContentOpacity.setOnSeekBarChangeListener(new SimpleSeekListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                contentOpacityValue.setText(progress + "%");
                Prefs.setContentOpacityPct(MainActivity.this, progress);
            }
        });

        switchTouch.setChecked(Prefs.touchThrough(this));
        switchTouch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            Prefs.setTouchThrough(MainActivity.this, isChecked);
            if (isChecked) {
                Toast.makeText(this, "触摸穿透已开启，可在负载监视器设置页关闭", Toast.LENGTH_LONG).show();
            }
        });

        switchTheme.setChecked(Prefs.darkMode(this));
        switchTheme.setOnCheckedChangeListener((buttonView, isChecked) -> {
            Prefs.setDarkMode(MainActivity.this, isChecked);
            if (Build.VERSION.SDK_INT >= 31) {
                UiModeManager manager = (UiModeManager) getSystemService(UI_MODE_SERVICE);
                if (manager != null) {
                    manager.setApplicationNightMode(isChecked
                            ? UiModeManager.MODE_NIGHT_YES : UiModeManager.MODE_NIGHT_NO);
                }
            } else {
                recreate();
            }
        });

        int intervalMs = Prefs.intervalMs(this);
        applyIntervalUi(intervalMs);
        seg0.setOnClickListener(v -> selectInterval(500));
        seg1.setOnClickListener(v -> selectInterval(1000));
        seg2.setOnClickListener(v -> selectInterval(2000));
        seg3.setOnClickListener(v -> selectInterval(3000));
    }

    private void selectInterval(int ms) {
        Prefs.setIntervalMs(this, ms);
        applyIntervalUi(Prefs.intervalMs(this));
    }

    private void applyIntervalUi(int ms) {
        styleSegment(seg0, ms == 500);
        styleSegment(seg1, ms == 1000);
        styleSegment(seg2, ms == 2000);
        styleSegment(seg3, ms == 3000);
    }

    private void styleSegment(TextView v, boolean selected) {
        v.setBackgroundResource(selected ? R.drawable.bg_segment_selected : R.drawable.bg_segment_normal);
        v.setTextColor(selected ? getColor(R.color.button_text) : getColor(R.color.text_dim));
        v.setTypeface(android.graphics.Typeface.create("sans-serif-medium",
                selected ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL));
    }

    private void setupActions() {
        findViewById(R.id.row_overlay).setOnClickListener(v -> openOverlaySettings());
        findViewById(R.id.row_root).setOnClickListener(v -> showModeDialog(false));
        findViewById(R.id.row_qs).setOnClickListener(v -> showQsHelp());

        btnStart.setOnClickListener(v -> startMonitor());
        btnStop.setOnClickListener(v -> {
            OverlayService.stop(this);
            btnStart.postDelayed(this::refreshRunningState, 250);
            Toast.makeText(this, "悬浮窗已停止", Toast.LENGTH_SHORT).show();
        });
    }

    private void showQsHelp() {
        new AlertDialog.Builder(this)
                .setTitle("控制中心快捷开关")
                .setMessage("1. 下拉控制中心\n"
                        + "2. 点右上角的编辑/铅笔按钮\n"
                        + "3. 在可用开关里找到「负载监视器」，拖到快捷开关区域\n\n"
                        + "之后点一下启动悬浮窗，再点一下停止。"
                        + "首次使用仍需先在负载监视器里选好 Root 或 Shizuku。")
                .setPositiveButton("知道了", null)
                .show();
    }

    private void addShizukuListeners() {
        if (listenersAdded) return;
        try {
            Shizuku.addBinderReceivedListenerSticky(shizukuBinderListener);
            Shizuku.addRequestPermissionResultListener(shizukuPermissionListener);
            listenersAdded = true;
        } catch (Throwable ignored) {
        }
    }

    private void showModeDialog(boolean first) {
        if (first && firstModeDialogShown) return;
        firstModeDialogShown = true;
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("选择启动方式")
                .setMessage("Root：使用 su 读取内核节点。\n"
                        + "Shizuku：使用 Shizuku 的 shell 身份读取，不需要每次 su 授权。\n\n"
                        + "之后可以在「运行方式」里随时切换。")
                .setPositiveButton("Root", (d, w) -> chooseMode(Prefs.MODE_ROOT))
                .setNegativeButton("Shizuku", (d, w) -> chooseMode(Prefs.MODE_SHIZUKU))
                .create();
        dialog.setCancelable(!first);
        dialog.show();
    }

    private void chooseMode(String newMode) {
        if (OverlayService.isRunning()) {
            OverlayService.stop(this);
            btnStart.postDelayed(this::refreshRunningState, 250);
        }
        mode = newMode;
        Prefs.setExecMode(this, newMode);
        backendState = 0;
        backendHint = "";
        pendingStart = false;
        renderBackendState();
        checkBackend(true);

        if (Prefs.MODE_SHIZUKU.equals(newMode)) {
            btnStart.postDelayed(this::requestShizukuPermissionIfNeeded, 500);
        }
    }

    private void startMonitor() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "请先授予悬浮窗权限", Toast.LENGTH_SHORT).show();
            openOverlaySettings();
            return;
        }
        if (mode == null) {
            showModeDialog(true);
            return;
        }
        if (OverlayService.isRunning()) {
            Toast.makeText(this, "悬浮窗已在运行", Toast.LENGTH_SHORT).show();
            return;
        }
        if (backendState != 1) {
            pendingStart = true;
            backendState = 0;
            renderBackendState();
            checkBackend(true);
            if (Prefs.MODE_SHIZUKU.equals(mode)) requestShizukuPermissionIfNeeded();
            Toast.makeText(this, Prefs.MODE_SHIZUKU.equals(mode)
                    ? "正在检查 Shizuku 授权…" : "正在请求 Root 授权…", Toast.LENGTH_SHORT).show();
            return;
        }
        launchOverlay();
    }

    private void launchOverlay() {
        OverlayService.start(this);
        btnStart.postDelayed(this::refreshRunningState, 350);
        Toast.makeText(this, "悬浮窗已启动 · 长按悬浮窗可回到本页", Toast.LENGTH_LONG).show();
    }

    private void checkBackend(boolean force) {
        if (mode == null || backendCheckRunning) return;
        backendCheckRunning = true;
        final String checkedMode = mode;
        backendState = 0;
        renderBackendState();
        io.execute(() -> {
            boolean binder = false;
            boolean permission = false;
            boolean ready;
            if (Prefs.MODE_SHIZUKU.equals(checkedMode)) {
                binder = ShizukuShell.isBinderAlive();
                permission = binder && ShizukuShell.hasPermission();
                ready = binder && permission;
            } else {
                ready = RootShell.quickCheck();
            }
            final boolean fb = binder;
            final boolean fp = permission;
            runOnUiThread(() -> {
                backendCheckRunning = false;
                if (isDestroyed() || !checkedMode.equals(mode)) return;
                if (ready) {
                    backendState = 1;
                    backendHint = "";
                    renderBackendState();
                    if (pendingStart) {
                        pendingStart = false;
                        launchOverlay();
                    }
                } else {
                    backendState = 2;
                    if (Prefs.MODE_SHIZUKU.equals(checkedMode)) {
                        backendHint = fb ? "Shizuku 未授权" : "Shizuku 未运行";
                    } else {
                        backendHint = "Root 未授权";
                    }
                    renderBackendState();
                    if (pendingStart) {
                        if (Prefs.MODE_SHIZUKU.equals(checkedMode) && fb && !fp) {
                            requestShizukuPermission();
                        } else {
                            pendingStart = false;
                            if (Prefs.MODE_SHIZUKU.equals(checkedMode)) showShizukuDialog();
                            else showRootDialog();
                        }
                    }
                }
            });
        });
    }

    private void requestShizukuPermissionIfNeeded() {
        if (!Prefs.MODE_SHIZUKU.equals(mode)) return;
        if (!ShizukuShell.isBinderAlive()) {
            showShizukuDialog();
            return;
        }
        if (ShizukuShell.hasPermission()) {
            checkBackend(true);
            return;
        }
        requestShizukuPermission();
    }

    private void requestShizukuPermission() {
        try {
            Shizuku.requestPermission(REQ_SHIZUKU);
        } catch (Throwable t) {
            showShizukuDialog();
        }
    }

    private void showRootDialog() {
        new AlertDialog.Builder(this)
                .setTitle("需要 Root 权限")
                .setMessage("负载监视器通过 su 读取内核的 CPU / GPU 频率、温度、DDR 与功耗节点。\n\n"
                        + "请在 Root 管理器中允许「负载监视器」，然后点按「重新检测」。")
                .setPositiveButton("重新检测", (d, w) -> checkBackend(true))
                .setNegativeButton("取消", null)
                .show();
    }

    private void showShizukuDialog() {
        new AlertDialog.Builder(this)
                .setTitle("需要 Shizuku")
                .setMessage("请先安装并启动 Shizuku，然后在 Shizuku 中允许「负载监视器」使用 API。\n\n"
                        + "如果已经启动 Shizuku，点「重新检测」；如果还没启动，点「打开 Shizuku」。")
                .setPositiveButton("打开 Shizuku", (d, w) -> openShizukuApp())
                .setNegativeButton("重新检测", (d, w) -> {
                    backendState = 0;
                    checkBackend(true);
                    btnStart.postDelayed(this::requestShizukuPermissionIfNeeded, 500);
                })
                .show();
    }

    private void openShizukuApp() {
        Intent intent = getPackageManager().getLaunchIntentForPackage(SHIZUKU_PACKAGE);
        if (intent == null) {
            Toast.makeText(this, "未安装 Shizuku", Toast.LENGTH_LONG).show();
            return;
        }
        try {
            startActivity(intent);
        } catch (Throwable t) {
            Toast.makeText(this, "无法打开 Shizuku", Toast.LENGTH_SHORT).show();
        }
    }

    private void refreshPermissions() {
        boolean overlay = Settings.canDrawOverlays(this);
        if (overlay) {
            dotOverlay.setBackgroundResource(R.drawable.bg_dot_ok);
            subOverlay.setText("已允许，可显示在其他应用上层");
            setPill(pillOverlay, "已允许", 1);
        } else {
            dotOverlay.setBackgroundResource(R.drawable.bg_dot_warn);
            subOverlay.setText("点按前往系统设置授权");
            setPill(pillOverlay, "去开启", 2);
        }

        renderBackendState();
    }

    private void renderBackendState() {
        if (mode == null) {
            titleRoot.setText("运行方式");
            dotRoot.setBackgroundResource(R.drawable.bg_dot_warn);
            subRoot.setText("首次启动请选择 Root 或 Shizuku");
            setPill(pillRoot, "选择", 0);
            return;
        }

        final boolean shizuku = Prefs.MODE_SHIZUKU.equals(mode);
        titleRoot.setText(shizuku ? "Shizuku 权限" : "Root 权限");
        switch (backendState) {
            case 1:
                dotRoot.setBackgroundResource(R.drawable.bg_dot_ok);
                subRoot.setText(shizuku ? "已连接 Shizuku（shell UID）" : "已连接 su，可读取内核数据");
                setPill(pillRoot, shizuku ? "Shizuku" : "Root", 1);
                break;
            case 2:
                dotRoot.setBackgroundResource(R.drawable.bg_dot_warn);
                if (shizuku) {
                    subRoot.setText("Shizuku 未运行或未授权，点按切换/重试");
                } else {
                    subRoot.setText("点按重新检测；需在 Root 管理器中允许");
                }
                setPill(pillRoot, "未授权", 2);
                break;
            default:
                dotRoot.setBackgroundResource(R.drawable.bg_dot_warn);
                subRoot.setText(backendCheckRunning ? "正在检测…" : "等待检测");
                setPill(pillRoot, "检测中", 0);
                break;
        }
    }

    private void setPill(TextView view, String text, int state) {
        view.setText(text);
        if (state == 1) {
            view.setBackgroundResource(R.drawable.bg_pill_ok);
            view.setTextColor(getColor(R.color.ok));
        } else if (state == 2) {
            view.setBackgroundResource(R.drawable.bg_pill_warn);
            view.setTextColor(getColor(R.color.warn));
        } else {
            view.setBackgroundResource(R.drawable.bg_pill_neutral);
            view.setTextColor(getColor(R.color.text_dim));
        }
    }

    private void refreshRunningState() {
        boolean running = OverlayService.isRunning();
        btnStop.setEnabled(running);
        btnStop.setAlpha(running ? 1f : 0.45f);
        btnStart.setText("启动悬浮窗");
    }

    private void openOverlaySettings() {
        Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + getPackageName()));
        try {
            startActivity(intent);
        } catch (Throwable t) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION));
            } catch (Throwable t2) {
                Toast.makeText(this, "无法打开悬浮窗设置，请到系统设置中手动授权", Toast.LENGTH_LONG).show();
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshPermissions();
        refreshRunningState();
        if (mode != null && backendState == 0 && !backendCheckRunning) {
            checkBackend(false);
        }
    }

    @Override
    protected void onDestroy() {
        if (listenersAdded) {
            try {
                Shizuku.removeBinderReceivedListener(shizukuBinderListener);
                Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener);
            } catch (Throwable ignored) {
            }
        }
        io.shutdownNow();
        super.onDestroy();
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private abstract static class SimpleSeekListener implements SeekBar.OnSeekBarChangeListener {
        @Override
        public void onStartTrackingTouch(SeekBar seekBar) {
        }

        @Override
        public void onStopTrackingTouch(SeekBar seekBar) {
        }
    }
}
