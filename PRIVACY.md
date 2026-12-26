# 隐私政策 / Privacy Policy

> **适用项目：** MistCompass（晨雾罗盘，开源 Android 位置调试模块）
> **版权方：** `luo-5`
> **最后更新：** 2026-12-27
>
> 本政策以简体中文版本为准，如实披露本软件的权限使用与本地数据处理方式。

---

## 一、核心承诺：零遥测、无自建服务器

1. **本项目不运营任何后端服务器，不内置任何统计分析、广告推送、崩溃上报或第三方遥测 SDK。**
2. 除下表说明的设备本地处理外，本软件不会主动收集、存储、上传或向任何第三方出售您的个人身份信息、真实位置、模拟坐标、收藏地点、应用列表或使用记录。

## 二、权限与本地数据处理明细

本软件在 `AndroidManifest.xml` 中申请及运行期接触的数据严格限制如下：

| 权限 / 数据类别 | 实际用途 | 数据流向与风险提示 |
| --- | --- | --- |
| **模拟位置与前台服务 (`ACCESS_MOCK_LOCATION` / `FOREGROUND_SERVICE_SPECIAL_USE` / `POST_NOTIFICATIONS`)** | 用于悬浮摇杆前台通知，以及“独立模式”下向系统 `LocationManager` 测试接口分发调试坐标与展示运行状态及自动停止通知 | 完全在设备本地运行，不上传任何位置数据；停止模拟后立即销毁测试 Provider |
| **Root 权限调用（可选）** | 仅在用户选择“独立模式”且尚未在开发者选项授权时，执行标准命令 `appops set <pkg> android:mock_location allow` | 不修改系统分区、不读取其他应用数据、不收集任何信息 |
| **网络访问 (`INTERNET`)** | **仅用于**在“地图选点”界面 (`MapPickerActivity`) 加载第三方地图瓦片图像 | 请求由您的设备直接发送至地图瓦片服务器（如 `tile.openstreetmap.org` 等）。**瓦片服务器能够获知您的公网 IP 地址、自定义 User-Agent 及您正在浏览的地图区域**，相关数据处理受对应地图服务商隐私政策约束。除地图选点外，本软件其余页面与 Hook 模块不发起任何网络请求。 |
| **查询已安装应用 (`QUERY_ALL_PACKAGES`)** | 在“状态自检”中按包名和 UID 本地查询生效原因，在“应用选择器”中列举设备上的应用名称、包名与图标，供用户勾选目标应用及过滤敏感排除清单 | **仅在设备本地内存中读取和展示**，不会保存完整应用清单，也不会上传至任何网络节点。 |
| **剪贴板读取与写入** | 仅在用户主动点击粘贴坐标、复制坐标、复制模拟 NMEA 报文或复制脱敏报告时读写系统剪贴板文本 | 不会在后台监听或自动读取剪贴板，数据仅留在本地输入框或剪贴板中。 |
| **本地配置与收藏地点** | 保存工作模式、模拟坐标、精度抖动、轨迹参数及用户选择的包名列表 | 全部保存于本地应用私有目录：独立模式主配置存储于仅本应用可读的 `mistcompass_standalone_config`（`MODE_PRIVATE`）。**特别提示：当激活 LSPosed 框架时，为便于跨进程（`system_server` / `com.android.phone`）读取增强模式配置，同步文件 `mistcompass_location_config` 采用 LSPosed `xposedsharedprefs` 机制托管（底层对宿主可见）；当切回「独立模式」或关闭模拟时，应用会自动将该同步文件覆写为最小停用脱敏标记（`enabled=false`, `workMode=STANDALONE`，清空坐标、轨迹与目标包名）。同时请注意：增强模式「全局模式」下，`com.google.android.gms` 等系统级融合定位代理未被列入 20 项排除清单，可能影响依赖融合缓存的第三方应用，请在需要严格隔离时改用按应用白名单模式。** |
| **最近足迹** | 保存启用模拟时使用的最近 15 个不同的目标坐标（轨迹模式记录起点） | 仅保存在应用私有目录，不同步至共享配置，可在位置页清空。 |
| **多折点轨迹** | 保存航点、播放进度、暂停状态和倍速 | 与模拟配置一同保存，增强模式启用时共享给框架。仅在主动导入或导出时通过系统文件选择器访问指定文档。 |
| **桌面快捷方式** | 向系统桌面发布前三个收藏的名称及内部标识 | 桌面可能展示名称，快捷方式不携带坐标。仅同意条款后可填入对应地点。 |
| **场景方案与收藏标签** | 本地私有存储 | 保存命名方案的模拟参数、坐标、路径及应用范围和收藏的标签、置顶状态。仅在用户主动操作时通过系统文件选择器导入或导出明文 JSON 方案；请自行保管导出文件。 |
| **隐私模糊** | LSPosed 增强模式中对系统收到的定位实时执行会话固定圆偏移或网格量化 | 仅本地内存处理，不存储、上传或记录原始坐标。模式、半径与会话随机值按增强模式配置同步，随机值不随方案导出。 |
| **单应用策略** | 在增强模式下为指定包名保存固定坐标、模糊半径、轨迹或放行策略 | 仅保存在本地配置和用户选择导出的方案文件中；增强模式启用时供框架读取。受限应用、核心 UID 与模块自身不应用模拟策略。 |
| **离线地理工具、城市索引与瓦片源** | 离线计算、在内置城市表中检索和保存自定义 HTTPS 瓦片模板 | 输入的坐标与城市查询不上传；在地图中跳转会请求该区域瓦片。瓦片源名称、坐标系、模板（可能包含密钥）和选中状态仅存应用私有目录，不随方案导出。 |
| **脱敏诊断报告** | 用户主动复制或通过系统文件选择器保存文本 | 只输出版本、系统 API 级别与架构、权限和运行状态、配置匹配状态及数量等摘要，不包含坐标、包名、地点名称、瓦片地址或设备序列号。 |
| **悬浮窗 (SYSTEM_ALERT_WINDOW)** | 仅在用户打开可选悬浮摇杆时申请，使用带通知的特殊用途前台服务，在其他应用上方显示可关闭的控制器 | 只处理摇杆自身的触摸操作，不读取其他窗口内容。模拟坐标和短时运动参数按当前工作模式在本地更新；关闭模拟、撤回权限或退出摇杆即移除。 |
| **可选真实轨迹录制 (ACCESS_FINE_LOCATION / ACCESS_COARSE_LOCATION / FOREGROUND_SERVICE_LOCATION)** | 仅在主动点击开始录制后按需请求定位和通知权限，使用有持续通知的位置前台服务，可随时停止；不申请后台定位 | 不进行静默后台采集，不上传原始轨迹。最多 5000 点暂存内存，新录制或进程终止即清除。只在主动导出时写入指定 GPX 文件；主动导入回放并保存后，按普通模拟轨迹规则处理。 |
| **模拟卫星与 NMEA 预览** | 根据保存的模拟坐标或轨迹和当前时间在本地生成，不调用真实卫星接口 | 报文含模拟坐标，仅主动复制时写入剪贴板，不纳入脱敏诊断报告。 |
| **可选本机 ADB 调试控制** | 默认关闭，开关仅保存在私有配置中。在应用内完成首启同意并主动开启后，仅允许本机 Shell（UID 2000）或 Root（UID 0）调用 ContentProvider | 仅支持设置模拟点、导入小型 GPX、启动、停止及读取脱敏摘要。配置强制过滤内置排除清单。接口不提供坐标、目标包名、收藏或文件读取。输入的模拟参数按当前模式本地保存；命令可能留在调试主机历史记录中。 |
| **运行日志** | 在 Hook 命中或异常时调用 `XposedBridge.log` 输出诊断信息 | 仅写入本地 LSPosed 日志。**默认日志已脱敏**：坐标仅输出 2 位小数近似值、包名以 `<pkg>` 占位（除非开发者显式开启详细日志）；提交公开 Issue 前仍建议核查。 |
| **同意状态记录** | 记录首次启动是否已完成免责声明确认 | 仅保存在本地私有 `SharedPreferences`，包含布尔标志与同意时间戳，不关联任何设备指纹或账号。 |

## 三、第三方服务说明

当您主动打开“地图选点”界面时，您的设备会与第三方地图瓦片服务器直接通信。请您在使用前自行查阅 OpenStreetMap Foundation 等相应服务商的隐私政策。

## 四、儿童隐私

本软件不面向未满 18 周岁的未成年人提供服务，也不有意收集任何未成年人的信息。

## 五、公开渠道信息提示

当您在 GitHub Issues、讨论区或社交平台上传截图、配置文件或日志时，请自行遮挡您的位置坐标、常用地点名称、设备型号及个人账号信息。您主动公开的信息不在本项目方的控制范围内。

## 六、政策更新与联系

若未来版本引入任何新的权限或联网功能，本政策将同步更新并如实披露。如有隐私相关疑问，请通过 GitHub 仓库（`https://github.com/luo-5`）与维护者联系。

---

## English Summary (For Reference Only)

This Software operates **no backend servers** and includes **no analytics, ads, crash reporting, or telemetry SDKs**. The local debug provider is off by default and accepts only UID 0 or 2000 after consent and an explicit private opt-in. It can update simulation settings and returns only aggregate status. Track recording requests fine or coarse location only when explicitly started. It runs in a visible location foreground service with a stop action. Points stay in memory until replaced or the process ends, unless exported to GPX or saved as a simulated route by the user. No background location permission or uploads are used. The optional floating joystick uses SYSTEM_ALERT_WINDOW only on request and runs as a visible special-use foreground service. In Standalone Mode, `ACCESS_MOCK_LOCATION` / `FOREGROUND_SERVICE_SPECIAL_USE` / `POST_NOTIFICATIONS` (and optional local Root `appops` grant) are used solely to dispatch local test coordinates via Android's `LocationManager` TestProvider API and display running / auto-stop notifications. `INTERNET` is used solely in the Map Picker to fetch map tiles (tile servers can see your IP address and viewed map region). `QUERY_ALL_PACKAGES` is used locally to list apps in the App Picker and check effective scope in Status Diagnostics. Clipboard is accessed only on explicit user button taps. Standalone configurations and the up to 15 recent locations are saved privately (`MODE_PRIVATE`), while LSPosed Enhanced Mode syncs a shared preference file via LSPosed `xposedsharedprefs` (which is scrubbed to a minimal disabled state when stopping or switching back to Standalone Mode). Diagnostic logs written locally via `XposedBridge.log` redact coordinates and package names by default, but you should still review logs before sharing publicly.
