# 负载监视器

不想用scene又想看游戏负载，仿照scene的负载监视器制作，用 Root 或 Shizuku 读取 `/proc` 和 sysfs，在游戏上方显示实时数据。

## 功能

- CPU / GPU 负载圆环，按 25% 一档从绿色渐变到红色
- 电池电量圆环，按 10% 一档从红色渐变到绿色，并显示电池温度
- CPU 超大核当前频率、GPU 频率与负载
- DDR 速率、CPU 温度、FPS、电池功率、内存和 Swap
- 点按在完整面板和三环紧凑条之间切换
- 可拖动、可调整大小、背景和内容透明度可分别调节
- 深色 / 浅色主题
- 控制中心快捷开关
- 采样间隔 0.5s / 1s / 2s / 3s
- 停止时只关闭悬浮窗和采样，不结束应用进程

## 使用

1. 安装后打开应用，选择 **Root** 或 **Shizuku**。
2. 授予悬浮窗权限。
3. 点「启动悬浮窗」。

Root 模式需要设备已 Root，且允许应用使用 `su`。Shizuku 模式需要先启动 Shizuku 服务，并在 Shizuku 中允许本应用使用 API。

首次启动时需要手动选择运行方式，之后可以在设置页的「运行方式」中切换。

### 控制中心

下拉控制中心，点编辑，找到「负载监视器」并添加。点一下启动，再点一下停止。

## 数据

| 项目 | 来源 |
| --- | --- |
| CPU 负载 | `/proc/stat` 增量 |
| CPU 频率 | `cpufreq/policy*/scaling_cur_freq` |
| GPU 频率 | `kgsl` 或 devfreq |
| GPU 负载 | `gpu_busy_percentage` / `gpubusy` / devfreq 兜底 |
| DDR | debugfs `measure_only_mccc_clk`，读不到时用 `bus_dcvs/DDR` |
| FPS | `measured_fps` |
| 温度 | `thermal_zone*` |
| 电池功率 | `BatteryManager.CURRENT_NOW` + 电池电压 |
| 内存 / Swap | `/proc/meminfo` |

不同机型的节点路径不完全相同，应用会在启动时探测一次。找不到的项显示 `--`。

功率符号按电池对外功率计算：电池输出为负，外部向电池充电为正。部分机型的电量计方向与 AOSP 文档相反，当前代码对此做了取反；如果更换机型后符号相反，可在 `MetricsCollector` 中调整。

## 构建

需要 JDK 17 和 Android SDK 35。

```bash
./gradlew assembleRelease
```

Windows：

```bat
gradlew.bat assembleRelease
```

Linux / macOS 如果 `gradlew` 没有执行权限，先运行 `chmod +x gradlew`。

APK 位于 `app/build/outputs/apk/release/`。未配置签名时输出未签名 APK。

每次构建会根据时间生成 `versionCode` 和 `versionName`，不需要手动改版本。

发布签名：

1. 复制 `keystore.properties.example` 为 `keystore.properties`
2. 填入 keystore 路径、store 密码、alias 和 key 密码
3. 重新执行 `assembleRelease`

`keystore.properties`、`*.jks`、`*.keystore` 已在 `.gitignore` 中排除，不要提交到仓库。

GitHub Releases 页面提供构建好的 APK。切换到不同签名的构建前，需要先卸载旧版本。

Shizuku API 13.1.5 的 AAR 已放在 `app/libs/`，构建时不需要额外下载。

## 权限

- `SYSTEM_ALERT_WINDOW`：显示悬浮窗
- `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_SPECIAL_USE`：保持采样服务运行
- `moe.shizuku.manager.permission.API_V23`：使用 Shizuku
- 无网络权限

## 第三方

- [Shizuku API](https://github.com/RikkaApps/Shizuku-API)，MIT License
- AndroidX Annotation，Apache License 2.0

## License

MIT
