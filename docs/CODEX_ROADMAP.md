# MistCompass 后续全阶段开发规划（v0.2.0 – v0.4.0 · Codex 临时任务书）

> **说明**：本文件为供远程 AI 编程助手（Codex）按阶段推进开发的临时工程规划文档，待全部阶段验收完成后可于正式发布前删除。  
> **前置基线**：默认基于已完成并验证的 `v0.1.0` 集成分支（包含中英双语、晨雾深色模式、状态自检、安全自动停止、最近足迹、海拔/推送间隔、剪贴板多格式解析及 `RestrictedPackages` 纯 Kotlin 解耦）。  
> **强制规范**：开工前必须先完整阅读仓库根目录 [`AGENTS.md`](../AGENTS.md)，严格遵守全部合规红线、架构边界与验证门禁。

---

## 全局硬性要求（适用于所有阶段与全部子任务）

1. **合规不可妥协**：
   - 严禁削弱、隐藏、绕过或为 [`RestrictedPackages.kt`](../app/src/main/java/io/github/luo5/mistcompass/config/RestrictedPackages.kt) 增加开关/白名单；新功能（多折点轨迹、方案导入、模糊隐私、单应用策略、悬浮摇杆、ADB 调试接口等）在 Hook 层与配置层均必须强制执行 20 项排除清单。
   - `RestrictedPackages.kt` 必须继续保持**纯 Kotlin、零 `io.github.luo5.mistcompass.R` 依赖**，文案映射统一放在 `ui/RestrictedPackagesFormatter.kt`。
   - 除首次启动 `ConsentDialog`（3 秒倒计时 + 输入「我同意」）外，**严禁新增任何二次确认弹窗或常驻警告横幅**。
   - 严禁硬编码商业地图瓦片 URL 或专有地图 SDK；严禁引入遥测/广告/统计 SDK；所有文案与命名保持中性技术研究风格。
2. **双语、深色模式与隐私同步**：
   - 所有新增用户可见文案必须同时写入 `app/src/main/res/values/strings.xml` 与 `app/src/main/res/values-en/strings.xml`（单元测试 `RestrictedPackagesTest.translationsPreserveKeysArgumentsAndConsentPhrase` 会自动校验键值与占位符 100% 对齐）。
   - 所有新增界面、控件与 HTML 元素必须适配浅色与 `values-night` 深色主题，交互触控目标 `>= 48dp`，处理系统栏安全区（window insets）。
   - 若新增 Android 权限（仅允许按需、可选申请）或新的本地持久化数据类别，**必须同步更新根目录 `PRIVACY.md` 与 `app/src/main/assets/legal/PRIVACY.md`**，并确保 5 份法律文档根目录与 `assets/legal/` 逐字节一致。
   - 每个新增 `.kt` 文件顶部必须包含：
     ```kotlin
     // SPDX-License-Identifier: GPL-3.0-only
     // Copyright (C) 2026 luo-5
     ```
3. **版本与提交纪律**：
   - 严禁自行修改 `versionCode` / `versionName` 或打 Git Tag；严禁直接推送 `main`。
   - 每个任务开独立功能分支（命名见各任务标题），核心逻辑尽量下沉到纯 JVM 类并附带完整 JUnit 4 单元测试（覆盖正常路径、畸形输入、`NaN`/`Infinity`、越界与 `RestrictedPackages` 强排除）。
4. **每个分支完成前的必过验证门禁**：
   ```bash
   ./gradlew testDebugUnitTest --no-daemon
   ./gradlew assembleDebug --no-daemon
   node scripts/test_map_picker.mjs
   diff -u DISCLAIMER.md app/src/main/assets/legal/DISCLAIMER.md
   diff -u PRIVACY.md app/src/main/assets/legal/PRIVACY.md
   diff -u TERMS_OF_USE.md app/src/main/assets/legal/TERMS_OF_USE.md
   diff -u THIRD_PARTY_NOTICES.md app/src/main/assets/legal/THIRD_PARTY_NOTICES.md
   diff -u LICENSE app/src/main/assets/legal/LICENSE.txt
   ```

---

## 阶段二（`v0.2.0`）：轨迹引擎与高频效率跃升

### 任务 2.1 · 分支 `feat/v0.2-polyline-gpx`：多折点轨迹 + GPX/KML 导入导出 + 播放控制
- **纯 JVM 多折点轨迹引擎（`util/PolylineRouteEngine.kt`）**：
  - 支持 `>= 2` 个航点（上限 `2000` 个点，超限安全截断或提示）的折线路径插值、分段累计球面距离、实时航向角平滑计算、总里程与预计耗时计算。
  - 支持 `ONCE` / `LOOP` / `PING_PONG` 三种循环模式、倍速调节（`0.5x / 1.0x / 2.0x / 4.0x`）、**暂停 / 继续 / 进度拖拽（`0.0..1.0`）** 状态机，并与 `AutoStop`（单次折线跑完自动停止）无缝衔接。
  - **向后兼容**：保留 `ConfigManager.MockConfig` 现有起终点字段，新增可选多折点序列化字段与播放状态字段；仅有两个点时自动与既有双点行为完全一致，做好 `normalizeConfig` 边界校验与 `sanitizeDisabledWorldConfig` 停用脱敏。
- **纯 JVM GPX / KML 解析与导出（`util/GpxKmlCodec.kt`）**：
  - 严格禁用 XML DOCTYPE / 外部实体（防 XXE 注入），设置最大文件体积上限（如 `2 MB`）与点数上限（`2000`）。
  - 解析支持标准 GPX 1.1（`<trkpt>` / `<rtept>` / `<wpt>`）及 KML（`<LineString><coordinates>`），跳过并校验非法/`NaN`/越界坐标；支持将当前多折点路径导出为标准 GPX 1.1。
  - 导入/导出通过系统 SAF（`ACTION_OPEN_DOCUMENT` / `ACTION_CREATE_DOCUMENT`），**不申请任何存储权限**。
- **地图选点页多折点绘制模式（`MapPickerActivity.kt` + `assets/map_picker.html`）**：
  - 增加可选的“绘制多折点轨迹”启动模式：支持连续点击添加航点、绘制折线与序号标注、撤销上一点、清空重画、实时显示总里程，确认后回传航点列表。
  - 在 `scripts/test_map_picker.mjs` 补充折线绘制、撤销、清空与中英文/深色模式回归断言。
- **单元测试**：覆盖多段插值、零长度重复点、暂停/恢复/拖拽进度、倍速、三种循环、`AutoStop` 折线完成触发、合法与畸形/XXE GPX/KML 解析与导出回环。

### 任务 2.2 · 分支 `feat/v0.2-quick-controls`：快捷设置磁贴 + 通知栏暂停/继续 + 桌面快捷方式
- **状态栏快捷设置磁贴（`service/MistCompassTileService.kt`）**：
  - 实现 `TileService`（Manifest 声明 `BIND_QUICK_SETTINGS_TILE`），显示当前模式与运行态（`STATE_ACTIVE` / `STATE_INACTIVE` / `STATE_UNAVAILABLE`）。
  - 点击一键启停已保存配置：若用户尚未完成首次 `ConsentDialog` 同意，则安全拉起主界面而不直接启动模拟；独立模式负责启动/停止 `StandaloneLocationService`，增强模式负责安全切换保存配置并刷新脱敏状态。
- **通知栏轨迹控制增强（`StandaloneLocationService.kt`）**：
  - 当轨迹模拟运行中，在常驻通知中增加「暂停 / 继续」操作按钮（`ACTION_TOGGLE_PAUSE`），与「停止」按钮共存，并通过现有本地状态广播同步回 `MainActivity`，全部通知文案遵循应用内语言（`localized.getString`）。
- **常用收藏桌面快捷方式（`ui/ShortcutHelper.kt`）**：
  - 使用 `ShortcutManagerCompat` 动态发布前 3 个常用收藏地点作为长按桌面图标快捷方式（收藏增删改或清空时同步刷新）；点击后安全进入 `MainActivity` 应用对应收藏坐标（同样不绕过首启 `ConsentDialog`）。
- **纯 JVM 单元测试**：抽出磁贴状态决策与快捷方式条目构建器进行全覆盖单测。

### 任务 2.3 · 分支 `feat/v0.2-profiles-favorites`：场景方案与 JSON 备份恢复 + 收藏夹标签/搜索
- **场景方案管理与备份编解码（`config/ProfileStore.kt`、`config/BackupCodec.kt`）**：
  - 支持将当前完整参数（工作模式、坐标/坐标系、轨迹、精度/抖动/海拔/推送间隔、Wi-Fi/基站隔离、定时停止与目标包名）保存为多套命名场景方案，支持一键应用、重命名与删除，仅存本地私有存储。
  - 支持通过 SAF 导出/导入 JSON 备份（带 `schemaVersion = 1`，文件大小上限 `512 KB`）：导入时强制经过 `ConfigManager.normalizeConfig()` 与 `RestrictedPackages.filterAllowed()`，过滤所有非法字段、越界值与受限包名，并给出中性导入结果摘要（导入成功项数、自动过滤项数）。
  - 同步更新 `PRIVACY.md` 与 `app/src/main/assets/legal/PRIVACY.md` 说明场景方案仅存本地私有目录。
- **收藏夹升级（`config/FavoriteLocationStore.kt` + `ui/FavoritesDialog.kt`）**：
  - 为 `FavoriteLocation` 增加可选 `tags: List<String>` 与 `pinned: Boolean`（兼容旧版无该字段的 JSON），支持按名称/标签即时搜索过滤、置顶排序与编辑标签。
- **纯 JVM 单元测试**：覆盖方案 CRUD、损坏/超大/恶意 JSON 拒绝、导入自动剔除全部 20 项 `RestrictedPackages`、收藏夹旧数据迁移与标签/置顶排序。

---

## 阶段三（`v0.3.0`）：隐私保护王牌与专业离线工具

### 任务 3.1 · 分支 `feat/v0.3-fuzzy-privacy`：隐私模糊圆 / 网格偏移（Fuzzy Privacy Offset）
- **纯 JVM 隐私偏移引擎（`util/PrivacyOffsetEngine.kt`）**：
  - 输入真实 WGS-84 坐标 `(lat, lng)`、模糊模式（`CIRCLE_ANCHOR` 稳定随机圆偏移 / `GRID_QUANTIZE` 网格中心量化）、半径档位（`500m / 1000m / 3000m / 5000m`）以及会话/时间窗口盐值（默认每 30 分钟平滑轮换或单次会话固定，避免连续随机抖动暴露圆心）。
  - 输出满足距离约束的合法 WGS-84 坐标（保证不超出极区与经度规范范围 `[-180, 180]`，严格纯数学实现）。
- **LSPosed 增强模式集成（`LocationHooker.kt` + `ConfigManager.kt` + `MainActivity.kt`）**：
  - 在 LSPosed 增强模式下支持选择「定位策略：固定坐标 / 动态轨迹 / 隐私模糊偏移」；隐私模糊模式下以系统收到的真实 `Location` 为输入实时做本地模糊变换（保留合理时间戳与精度半径 `>= 设定模糊半径`）。
  - 严格遵守 `RestrictedPackages`（20 项）、`appId < 10000` 与模块自身放行规则；独立模式下不提供模糊输入源时，UI 清晰说明该能力仅在 LSPosed 增强模式生效。
  - 隐私日志绝不打印真实原始坐标。同步更新两处 `PRIVACY.md`。
- **单元测试**：验证同一时间窗内偏移稳定性、最大偏移半径边界、极区/日界线跨界安全、网格量化幂等性及 `NaN`/非法输入防御。

### 任务 3.2 · 分支 `feat/v0.3-per-app-policies`：按应用独立位置策略（Per-App Profiles）
- **纯 JVM 策略解析器（`config/AppPolicyResolver.kt`）**：
  - 在 LSPosed 增强模式下，允许为单个非受限应用单独绑定策略：`FIXED_POINT`（自定义坐标）、`FUZZY_PRIVACY`（自定义半径）、`ROUTE`（跟随全局轨迹）或 `PASSTHROUGH`（显式放行真实位置）；未单独配置的应用遵循全局模式或默认策略。
  - **最高优先级不可覆盖**：无论如何配置，命中 `RestrictedPackages`、`appId < 10000` 或 `MODULE_PACKAGE_NAME` 一律强制返回 `PASSTHROUGH`。
- **Hook、配置与诊断联动**：
  - 扩展 `ConfigManager`（限制单应用策略最大条目数如 `64` 条，防止跨进程配置膨胀；停用或切独立模式时照常由 `sanitizeDisabledWorldConfig` 清空脱敏）。
  - 更新 `LocationHooker`、`EffectiveScopeEvaluator` 与 `DiagnosticsActivity`，查询单个应用时清晰展示“命中的具体策略与生效原因”。
- **单元测试**：穷举所有优先级冲突（受限包 > 系统核心 UID > 模块自身 > 单应用策略 > 全局策略）及跨用户共享 UID 场景。

### 任务 3.3 · 分支 `feat/v0.3-geo-tools-map`：离线地理工具箱 + 离线城市快搜 + 多自定义瓦片源管理
- **纯 JVM 离线地理工具箱（`util/GeoToolbox.kt`）**：
  - 纯原创 Kotlin 实现：批量多行 WGS-84 ↔ GCJ-02 ↔ BD-09 近似坐标转换（明确标注仅研究参考、非测绘精度）、两点大圆测距（米/公里）与初始方位角、度分秒 ↔ 十进制度互转、Geohash 编解码（精度 1–12）。
  - 在应用内提供独立工具入口页面（如从关于页或位置页进入），100% 离线运行，不新增任何权限。
- **离线城市快搜（`util/OfflineCityIndex.kt` + `MapPickerActivity.kt`）**：
  - 内置轻量离线城市坐标表（约 100 个国内外主要城市的中英文名与粗略市中心坐标，零网络查询），在地图选点页提供搜索框秒搜跳转。
- **多自定义 HTTPS 瓦片源管理（`config/TileSourceStore.kt` + `MapPickerActivity.kt`）**：
  - 支持保存、切换、删除多个用户自行输入的命名 HTTPS 瓦片模板（每个源强制经 `MapTileValidator` 防 SSRF 校验，并记住各自坐标系）；默认源永久保留 **OpenStreetMap（WGS-84 + ODbL 署名）**，严禁预置任何商业地图 URL。
- **单元测试**：覆盖 BD-09/GCJ-02/WGS-84 互转精度边界、Geohash 编解码往返、城市中英文/模糊前缀搜索、多瓦片源 SSRF 拦截与上限控制。

### 任务 3.4 · 分支 `feat/v0.3-support-bundle`：一键导出脱敏诊断包
- **纯 JVM 脱敏诊断报告构建器（`util/DiagnosticsBundleBuilder.kt`）**：
  - 汇总：应用版本、`Build.VERSION.SDK_INT` / ABI、已保存工作模式、各项布尔权限/运行态、`ScopeProbe` 响应与配置版本匹配状态、自动停止/模糊模式/轨迹是否开启、已选应用数量（仅数字）。
  - **强制隐私脱敏红线**：报告中**绝不包含**精确坐标（完全省略或仅保留到整数/1 位小数区域级）、收藏地点名称、最近足迹、自定义瓦片 URL、具体目标包名列表或设备序列号。
- **UI 集成（`DiagnosticsActivity.kt`）**：增加「复制脱敏诊断报告」与「导出文本文件（SAF）」按钮。
- **单元测试**：构造含敏感坐标/包名/自定义 URL 的完整 `MockConfig`，断言生成报告中绝不出现任何敏感原文子串。

---

## 阶段四（`v0.4.0`）：实时交互与开发者自动化生态

### 任务 4.1 · 分支 `feat/v0.4-floating-joystick`：可选悬浮虚拟摇杆
- **纯 JVM 运动学步进器（`util/JoystickKinematics.kt`）**：
  - 根据摇杆归一化向量 `(dx, dy)`（`hypot <= 1.0`）、速度档位（步行/慢跑/骑行/驾车）与步进间隔，计算新 WGS-84 坐标、实时速度与航向角，处理极点防越界、经度归一化与 `NaN` 防护。
- **悬浮窗服务（`service/FloatingJoystickService.kt` + `ui/JoystickView.kt`）**：
  - 权限 `SYSTEM_ALERT_WINDOW` **完全按需申请**（用户未点开悬浮摇杆开关时绝不提示或跳转授权）。
  - 界面遵循晨雾青岚（Mist Teal）深浅双色风格：支持 360° 推杆实时漫游、四档速度切换、方向锁定/暂停、拖动位置、大小与透明度调节、贴边折叠为迷你罗盘球。
  - 双模同步：实时更新坐标并热刷新独立模式推送或 LSPosed 共享配置（不频繁刷爆磁盘，合理节流），退出或关闭模拟时自动移除悬浮窗。
  - **隐私文档同步**：更新根目录与 `assets/legal/` 的 `PRIVACY.md`，如实披露可选悬浮窗权限用途。
- **单元测试**：完整覆盖 `JoystickKinematics` 各方向角、速度档、日界线与极点边界。

### 任务 4.2 · 分支 `feat/v0.4-track-recorder`：真实轨迹录制器（GPX Recorder）
- **按需定位录制（`service/TrackRecorderService.kt` + `util/TrackRecorderBuffer.kt`）**：
  - 权限 `ACCESS_FINE_LOCATION` / `ACCESS_COARSE_LOCATION` **严格按需申请**（仅在用户主动点击「开始录制」时请求，绝不在启动时请求；通过可见前台通知运行，支持一键停止）。
  - **防自污染保护**：当模拟位置正在运行时禁止开始录制并提示先关闭模拟，避免把模拟点录成“真实轨迹”。
  - 纯 JVM 缓冲器 `TrackRecorderBuffer` 支持最小位移过滤（如 `< 2m` 去抖）、点位上限保护（`5000` 点）与标准 GPX 1.1 导出（通过 SAF 保存，或一键导入到阶段二的多折点轨迹引擎回放）。
  - **隐私文档同步**：更新两处 `PRIVACY.md`，明确披露该定位权限仅在用户主动点击录制轨迹时本地采集并保存为 GPX，绝不后台收集或上传。
- **单元测试**：覆盖缓冲器距离去抖、异常精度丢弃、上限保护与 GPX 导出格式校验。

### 任务 4.3 · 分支 `feat/v0.4-nmea-skyview`：NMEA 0183 报文生成与模拟卫星天空图
- **纯 JVM NMEA 0183 生成器（`util/NmeaGenerator.kt`）**：
  - 基于 `MockLocationFactory.Sample` 与 UTC 时间戳，纯算法生成标准 `$GPGGA`、`$GPRMC`、`$GPGSA`、`$GPGSV` 报文，严格计算 NMEA 0183 异或校验和（`*XX`）及度分格式（`DDMM.MMMM` / `DDDMM.MMMM`）与南北/东西半球标识。
  - 生成确定性、随时间平滑演变的模拟卫星列表（PRN、仰角 `5°–88°`、方位角 `0°–359°`、信噪比 SNR）。
- **UI 集成（`ui/SatelliteSkyView.kt`）**：
  - 自定义极坐标 Canvas 天空图视图（适配浅色/深色主题），在状态自检或轨迹详情中展示实时模拟卫星分布及最新 NMEA 报文预览（支持一键复制调试报文）。
- **单元测试**：校验所有 NMEA 句型正则、XOR 校验和数学正确性、南半球/西半球/零度经纬边界与卫星数量一致性。

### 任务 4.4 · 分支 `feat/v0.4-adb-automation`：开发者 ADB 自动化调试接口（默认关闭）
- **安全架构铁律（严禁使用无调用方校验的导出 BroadcastReceiver）**：
  - 使用独立 **`ContentProvider`**（例如 `io.github.luo5.mistcompass.debugcontrol`，`android:exported="true"`），通过 `call(method, arg, extras)` 暴露调试指令：
    - **三重门禁（缺一不可）**：
      1. 调用方 UID 强制校验：`val uid = Binder.getCallingUid()` **仅允许 `Process.SHELL_UID (2000)` 或 `Process.ROOT_UID (0)`**，其他任何第三方 App 调用一律立即抛出 `SecurityException`；
      2. 用户必须已在 App 内完成首次 `ConsentDialog` 同意；
      3. 用户必须在 App 内主动打开「开发者 ADB 调试控制」开关（**默认关闭**，保存在私有配置中）。
    - 支持动作：`set_point`（lat/lng/crs）、`start`、`stop`、`set_route_gpx`（限安全体积与点数）、`get_status`（仅返回脱敏摘要）。
    - **合规边界**：所有指令写入前强制走 `ConfigManager.normalizeConfig()` 与 `RestrictedPackages.filterAllowed()`，**绝不提供任何修改或关闭排除清单的指令**。
  - 同步在 `PRIVACY.md` 与 `assets/legal/PRIVACY.md`（以及 README 开发者章节）补充该可选本地接口的安全边界与用法示例（`adb shell content call ...`）。
- **纯 JVM 单元测试**：抽出 `DebugControlDispatcher` 校验调用方 UID 白名单（仅 0 / 2000 放行，10000+ 一律拒绝）、未同意条款拒绝、总开关关闭拒绝、参数越界/畸形输入拒绝，以及对 `RestrictedPackages` 的强制过滤。

---

## 执行建议与交付清单

- 建议严格按 **阶段二 → 阶段三 → 阶段四** 顺序推进；同一阶段内的各任务可分别从该阶段基线切独立分支，或按顺序合入阶段集成分支后再做回归验证。
- 每完成一个阶段，向用户汇总：
  1. 本阶段全部新分支/提交摘要与新增功能清单；
  2. 全部门禁命令输出（单测总数、JS 回归结果、Debug 构建结果、法律文档 diff）；
  3. 明确区分**已由 JVM/Node 验证项**与**需在已 Root + LSPosed 真机实测项**。
