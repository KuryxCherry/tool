# Pulse

开源、轻量、低环境暴露的 Android Root 功耗帧率监测、系统内镜像刷写与单域 LSPosed 应用管控工具，界面采用 Google Material 3 Expressive。

## 隐蔽性与轻量化设计

- 零常驻 Root 守护进程：关闭监测即彻底销毁 Root Shell 进程，不写入 `/data/local/tmp` 或系统分区，不开通任何本地 Socket/HTTP 端口。
- 单域 LSPosed 架构：基于现代 `libxposed` API 101/102（支持 API 102 热重载），仅声明 `system`（`system_server`）静态作用域，不注入任何三方应用进程；核心框架内仅安装精准 Hook 点，默认静默拦截，不托管任何后台守护或隐私日志服务。
- 零第三方冗余库：不依赖 `libsu`、Room、Hilt 或网络库，仅通过原生 `ProcessBuilder("su")` 管道和 `mksh` 内建 `read` 零派生读取硬件节点；应用配置通过 `libxposed` 官方 `RemotePreferences` 同步。
- 零无障碍监听与极低干扰悬浮窗：不使用 AccessibilityService，文件选取与导出全程走系统 SAF；悬浮窗采用原生轻量 `LinearLayout` 渲染并支持锁定穿透防误触。

## 核心功能

1. 应用功耗统计（W）：读取电池电流与电压节点，结合当前前台应用包名记录平均功耗、峰值功耗、耗电量（mAh，基于硬件库仑计与电流积分）与亮屏时长，支持单位自动探测与双电芯倍率校准，并支持导出 CSV。
2. 悬浮窗定时帧率测试：优先读取内核 DRM `measured_fps` 节点（或回退到仅测试期间按需启用的 `SurfaceFlinger --timestats`），支持定时/手动录制并计算均帧、1% / 5% Low 帧、P50/P90/P95/P99 帧时间分布、掉帧毛刺对齐、CPU/GPU 频载与限频比例、四路温度、进程内存 RSS 与系统可用内存走势、按需前台 Top 热点线程及核心驻留分布、能效比（FPS/W）与内建 KFAS 调度遥测，支持导出 CSV；悬浮窗支持精简胶囊、硬件扩展与详细面板三模式长按循环切换。
3. 应用管控（LSPosed + Root 双用，默认全空按需手选）：
   - 后台启动限制：在 `system_server` `ProcessList.startProcessLocked` 精准拦截未处于前台的应用后台自启，默认放行主动打开、前台已有任务及 NFC 卡片模拟（HCE）服务绑定。
   - 关联启动限制：拥有独立总开关与独立应用名单，在 `ActivityStarter.executeRequest` 同步拦截三方应用通过显式跳转、隐式 Action、URL Scheme 或广告跳转拉起已限制应用；用户从桌面、通知、NFC 碰一碰与系统选择器打开时正常放行。
   - 任务清理（划卡强杀）：仅在最近任务真实划掉卡片或一键清理时异步强杀对应应用的全部后台进程并保护同包其他前台任务，避免误杀任务切换中的前台界面或引起 WM 全局锁死锁。
   - 应用冻结与划卡回冻：支持多选批量冻结/解冻（三方及系统应用均可筛选，内置核心包防误操作保护与系统应用确认弹窗），支持一键解冻并启动及划卡自动回冻；未激活 LSPosed 时冻结操作自动回退为单次 Root 执行。
4. 系统内安全刷写镜像：按需唤醒单次 `su` 探测设备槽位与 `/dev/block/by-name` 分区，刷入前支持自动备份当前分区并计算 SHA-256，写入后强制回读字节级 SHA-256 校验。

## 本地与 CI 构建

项目配置为 AGP 9.1.1（内置 Kotlin 2.2.10）、Gradle 9.3.1、Compile SDK 37、Material 3 1.5.0 与 `libxposed` 102.0.0。推送到 GitHub 后，`.github/workflows/build.yml` 会自动编译 Debug 与 Release APK 并输出构建产物。
