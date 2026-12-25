# 栖忆 Android UI 卡顿排查与避坑指南

> **沉淀日期**：2026-12-25  
> **触发案例**：拖动顶部液态玻璃分段条（`LiquidGlassSegmentedControl`）从「对话」直接松手切到「设置」时，水滴回弹动画明显卡顿掉帧。  
> **适用范围**：后续所有 Android Jetpack Compose 页面、弹窗、自定义动效与 Tab 切换开发。

---

## 一、典型案例复盘：为什么拖液态玻璃到「设置」会卡一下？

顶部导航采用 [MainActivity.kt](../android/app/src/main/java/com/qiyi/companion/MainActivity.kt) 的 `when (selectedTab)` 切换 5 个顶层 Tab（配合 `SaveableStateProvider` 保存基础状态，但切走时会销毁旧 Tab 的 Composable 树）。

当手指拖动 `LiquidGlassSegmentedControl` 到「设置」并松手的**同一帧**：
1. 液态玻璃水滴立刻开始执行 `glassBlend: 1 -> 0`、`pressBulge: 1 -> 0` 与 `tailFraction` 弹性回弹动画（需要连续 12–18 帧 60/120fps 渲染）；
2. **同一帧** `SettingsScreen` 重新挂载首帧构图，原先代码触发了三重主线程阻塞叠加，导致水滴弹簧动画中间十几帧全部丢失，肉眼感知为“松手顿住一下再跳进设置页”。

---

## 二、本次全仓审计发现的 4 个真实性能坑与修复方案

### 坑 1（P0 · 最致命，占 80%+ 卡顿）：构图期在主线程同步扫描全机 App 名称
- **原位置**：`SettingsScreen.kt` 顶层 `remember(statusRefreshTick) { viewModel.listInstalledAppsCount() }` → `QiYiRepository.listInstalledAppsCount()` → `AppLauncherEngine.listLaunchableApps("", limit = 300)`。
- **为什么极慢**：
  - `listLaunchableApps` 调用 `PackageManager.queryIntentActivities()` 后，**在 UI 主线程对手机上 100～300 个已安装 App 逐个调用 `info.loadLabel(pm)`**（每次都跨 Binder IPC 解析对方 APK 的资源字符串表）并执行排序，最后把名称全部丢弃只取 `.size`！
  - 每次从「对话」切回「设置」，`remember` 随旧树销毁而失效，于是每次切进来都会锁死主线程 **150ms～500ms**。
  - 更冤的是该数字只显示在二级页 `subTab == 1`（「设置」）底部的「手机助理」卡片，默认展示的 `subTab == 0`（「我的」）根本不用。
- **修复**：
  1. 在 [AppLauncherEngine.kt](../android/app/src/main/java/com/qiyi/companion/data/agent/AppLauncherEngine.kt) 新增轻量 `countLaunchableApps()`：仅按 `activityInfo.packageName` 去重计数，**零 `loadLabel(pm)`、零排序**，并附 30 秒内存缓存；
  2. 在 [SettingsScreen.kt](../android/app/src/main/java/com/qiyi/companion/ui/screens/SettingsScreen.kt) 将计数与权限检查移入 `SettingsPreferencesTab`（`subTab == 1`）的 `LaunchedEffect` + `withContext(Dispatchers.IO)` 后台加载。

### 坑 2（P1）：主线程同步系统 IPC + 顶层一口气冷订阅 18 个 Flow + 巨型 `Column + verticalScroll`
- **原位置**：`SettingsScreen.kt` 顶层。
- **为什么卡**：
  - `QiYiAccessibilityService.isEnabledInSettings(context)`（ContentProvider 读取 `Settings.Secure`）与 `Settings.canDrawOverlays(context)`（Binder IPC）直接写在顶层 `remember` 中同步执行；
  - 顶层一次性订阅了 **18 个 `StateFlow`**（含 `auditLogs`、`fileSnapshots`、`agentSkills`、`mcpServers`、`mcpCachedTools`、`authorizedDirs` 等仅在 `subTab == 1` 用到的 Room 流），超过 `WhileSubscribed(5000)` 冷却时间后切回会同时唤醒多条 SQLite 查询并在首帧连续重组；
  - 整页用 `Column + verticalScroll`，切到 `subTab == 1` 时 8 张大卡片（1400+ 行 UI）在同一帧全部测量布局，无法按需懒渲染。
- **修复**：
  - 拆分顶层 `SettingsScreen` 为极轻外壳 + 独立的 `SettingsProfileTab`（仅订阅 6 个流）与 `SettingsPreferencesTab`（按需订阅其余流）；
  - 两个二级页滚动容器全部改为 **`LazyColumn`**，每张 `SettingsCard` 作为独立 `item(key = ...)`，首帧只测量视口可见卡片；弹窗（`AlertDialog` / `ModalBottomSheet`）保持挂载在 `LazyColumn` 外部。

### 坑 3（P1 · 全仓排查发现）：`LaunchedEffect` 默认在主线程执行磁盘扫描
- **原位置**：[WorkshopScreen.kt](../android/app/src/main/java/com/qiyi/companion/ui/screens/WorkshopScreen.kt) 中 `LaunchedEffect(Unit) { exportedFiles = viewModel.listExportedDocuments() }` 及点击回调。
- **为什么坑**：`LaunchedEffect` 与 `rememberCoroutineScope().launch {}` **默认运行在 `Dispatchers.Main`**，直接调用 `File.listFiles()` + `lastModified()` 排序属于主线程磁盘 I/O，文件一多就会在切进「工坊」时掉帧。
- **修复**：所有 `listExportedDocuments()` / `deleteExportedDocument()` 均切到 `withContext(Dispatchers.IO)` 执行。

### 坑 4（P2 · 全仓排查发现）：头像图片首次解码在主线程同步读取文件 / Base64
- **原位置**：[GardenComponents.kt](../android/app/src/main/java/com/qiyi/companion/ui/theme/GardenComponents.kt) 中 `GardenSealAvatar` 在 `remember(label)` 内同步调用 `AvatarImageHelper.decodeAvatarBitmap(label)`。
- **为什么坑**：命中内存缓存时很快，但冷启动首次切到「人设」或「我的」页面且用户/角色配置了图片头像时，缓存未命中会在主线程同步执行 `BitmapFactory.decodeFile` / `Base64.decode`。
- **修复**：在 [AvatarImageHelper.kt](../android/app/src/main/java/com/qiyi/companion/data/media/AvatarImageHelper.kt) 新增零阻塞纯内存查询 `getCachedAvatarBitmap()`；`GardenSealAvatar` 优先同步取缓存（零闪烁），未命中时经 `produceState` + `withContext(Dispatchers.IO)` 异步解码。

---

## 三、后续 Android UI 开发防卡顿红线（Review 自检清单）

凡新增或修改 Tab 页面、二级页、卡片列表或动效控件，合入前对照检查以下 5 条：

1. **禁止在 `@Composable` 体与 `remember {}` 中做任何同步重操作**
   - 严禁调用：`PackageManager` 查询/加载资源、`Settings.Secure` / `canDrawOverlays` 等系统 IPC、`File` 读写与 `listFiles()`、`BitmapFactory.decode*`、大 JSON 反序列化。
   - 正确姿势：统一放进 `LaunchedEffect` / `produceState` + **`withContext(Dispatchers.IO)`**，主线程仅持有轻量的初始状态值。
2. **`LaunchedEffect` 与 `scope.launch` 切记默认在主线程**
   - 不要以为包进了 `LaunchedEffect` 就异步不卡 UI——**没有 `withContext(Dispatchers.IO)` / `Dispatchers.Default` 依然跑在主线程**！
3. **只取计数绝不加载全量重字段**
   - 例如只需要 App 数量、文件数量、消息条数时，绝不要复用带 `loadLabel()` / 读正文 / 排序的重查询接口，应提供专用轻量计数 API（SQL `COUNT(*)` 或仅统计 key 集合）并按需加短时缓存。
4. **多子 Tab 页面按子 Tab 隔离 `collectAsStateWithLifecycle()`**
   - 不要在父容器顶层一口气收集所有子 Tab 的 Room `StateFlow`；拆成独立子 Composable，只在当前子 Tab 激活时订阅所需数据流，避免切换瞬间触发 SQLite 冷查询风暴。
5. **超过 3 张复杂卡片的长页面一律用 `LazyColumn`，不用巨型 `Column + verticalScroll`**
   - 每张卡片作为独立 `item(key = "...")`，让 Compose 只测量当前屏可见区域；`AlertDialog` / `ModalBottomSheet` 挂载在 `LazyColumn` 同级外层，避免随滚动回收。
