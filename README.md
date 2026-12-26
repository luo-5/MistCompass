# MistCompass（晨雾罗盘）

> 基于 **Kotlin + Android + LSPosed API** 的开源 Android GNSS 位置调试与位置隐私研究工具（**双模架构：默认免 LSPosed 独立模式 + 可选 LSPosed 增强模式**）。
>
> **许可证：** `GPL-3.0-only` | **当前版本：** `v0.0.2` | **仓库地址：** <https://github.com/luo-5/MistCompass>  
> **English Documentation:** [README_EN.md](./README_EN.md)

---

## ⚠️ 重要免责声明与禁止用途

在下载、编译或使用本项目前，请务必完整阅读 [`DISCLAIMER.md`](./DISCLAIMER.md) 与 [`TERMS_OF_USE.md`](./TERMS_OF_USE.md)。

1. **本项目仅用于个人技术研究、自有/获授权应用的功能调试与兼容性测试，以及合法前提下的位置隐私探索。**
2. **严禁用于**考勤/打卡/校园跑造假、网约车/外卖/快递刷单、干扰健康码或电子围栏/司法监管、绕过无人机禁飞区、诈骗、赌博、洗钱、游戏外挂、跟踪监视他人或规避第三方风控与安全机制。
3. **内置防滥用排除清单：** 本项目在 Hook 核心层（含全局模式）与 UI 层均硬编码排除了 20 个常见考勤办公、政务反诈交管、网约车与即时配送骑手端、校园打卡、主流银行支付等敏感应用（见 [`RestrictedPackages.kt`](./app/src/main/java/io/github/luo5/mistcompass/config/RestrictedPackages.kt)，亦可在应用「关于」页离线查阅），对其始终放行真实系统位置与原始网络信息。
4. **紧急安全提示：** 启用位置模拟期间（尤其是全局模式），切勿用于驾驶、户外探险或紧急救援等需要真实位置的场景。

---

## 一、核心功能

1. **双模定位引擎（默认独立模式 + 可选 LSPosed 增强模式）**
   - **独立模式（默认）**：免 LSPosed、免重启，通过 Android 标准 `LocationManager` 测试接口与前台服务（`StandaloneLocationService`）全局下发定点与动态轨迹坐标，支持 Root 一键 `appops` 授权或免 Root 开发者选项授权；
   - **LSPosed 增强模式（可选）**：在 `system_server`（`LocationProviderManager` / `LocationManagerService`）中按调用方包名/UID 精准分发位置对象，支持全局模式（自动排除 `appId < 10000` 系统核心 UID、模块自身及 20 项内置敏感应用排除清单）。
2. **无卫星信号时的主动位置分发**
   - 监听定位注册生命周期，在无硬件 GNSS 信号输入时可按配置周期主动向已选目标分发调试位置数据。
3. **多坐标系转换与动态轨迹仿真**
   - 支持 **WGS-84** 与 **GCJ-02** 坐标互转（公开数学近似公式，仅供参考，非测绘级精度）；
   - 支持起终点直线轨迹插值、实时速度与航向角计算，以及往返 / 单次 / 循环模式。
4. **位置隐私隔离与参数微调**
   - 可选对目标应用隔离周边 Wi-Fi 扫描结果及基站信息（需在 LSPosed 勾选 `com.android.phone`）；
   - 可选调节模拟精度范围、随机抖动幅度及是否保持原生 `Location` 对象标记（默认关闭）。
5. **交互式地图选点与常用地点收藏**
   - 原生 HTML5 Canvas 瓦片选点视图，支持坐标跳转、剪贴板识别与常用地点本地管理。
6. **离线条款与零遥测隐私设计**
   - 无任何后端服务器、统计或广告 SDK；全部配置与收藏仅保存在本地（详见 [`PRIVACY.md`](./PRIVACY.md)）。

---

## 二、运行模式与环境要求

1. **独立模式（默认 · 免 LSPosed、免重启，支持 Android 10–15）：**
   - **有 Root 设备**：首次开启时自动执行 `appops` 授权模拟位置并启动前台服务，即开即用、无需重启；
   - **无 Root 设备**：在系统「开发者选项 → 选择模拟位置信息应用」中选中「晨雾罗盘」即可运行。
2. **LSPosed 增强模式（可选）：**
   - 适合已安装 **LSPosed** 框架的 Root 设备；
   - 在 LSPosed 管理器中启用模块、勾选 **系统框架（`android`）**（及可选 `com.android.phone`）并重启一次，即可解锁按单个应用生效、内置敏感应用排除清单与 Wi-Fi/基站位置隐私隔离。

---

### 开发者使用本机 ADB 调试

仅在自有或获授权的测试设备上使用。完成首启同意后，在“关于”中打开“开发者 ADB 调试控制”。此开关默认关闭，仅存应用私有目录，不能由命令或方案导入开启。关闭开关会拒绝后续命令，包括状态查询。请先停止不再需要的模拟。

ContentProvider 只接受本机 Shell（UID 2000）和 Root（UID 0），先检查调用者，再核对同意记录与开关。仅支持以下五个动作，所有写入都会校验配置并强制过滤受限包，不提供修改排除清单的指令。独立模式需先在系统中取得模拟位置授权，增强模式需先在界面保存范围并保证框架配置可用。录制与模拟不能同时运行。

~~~sh
uri=content://io.github.luo5.mistcompass.debugcontrol
adb shell content call --uri "$uri" --method get_status
adb shell content call --uri "$uri" --method set_point --extra lat:s:31.2304 --extra lng:s:121.4737 --extra crs:s:WGS84
adb shell content call --uri "$uri" --method start
adb shell content call --uri "$uri" --method stop

# 在调试主机上将 UTF-8 GPX 文件编码为单行标准 Base64
track=$(base64 < test.gpx | tr -d '\r\n')
adb shell content call --uri "$uri" --method set_route_gpx --arg "$track"
~~~

- `set_point` 接收十进制纬度与经度，`crs` 可为 `WGS84`（默认）或 `GCJ02`。
- `set_route_gpx` 接收 2–2000 个有效点，解码后文件不得超过 64 KiB。命令行长度还受调试环境限制；更大的文件请从轨迹页导入。Base64 仅为编码，命令行与历史记录可能包含输入的坐标。
- 两个设置动作保留当前启停状态。`start` 和 `stop` 控制已保存的模拟。`ok` 表示命令处理结果，服务实际运行状态可再用 `get_status` 查询。该动作只返回工作模式、开关、服务和策略状态及目标数量。
- 接口不接受文件路径、网络地址或任意配置字段。未满足三项授权条件时抛出 `SecurityException`，校验失败返回 `ok=false`。

## 三、本地编译

```powershell
# 1. 配置 local.properties（指向本地 Android SDK）
# sdk.dir=C\:\\Users\\<User>\\android-dev\\android-sdk

# 2. 运行单元测试与 Debug 构建（建议可用内存 >= 2 GB）
# Windows:
.\gradlew.bat testDebugUnitTest assembleDebug
# Linux / macOS:
./gradlew testDebugUnitTest assembleDebug

# 3. 校验地图选点脚本逻辑
node scripts/test_map_picker.mjs
```

Release 签名支持通过根目录 `keystore.properties`（已被 `.gitignore` 忽略）或环境变量 `MISTCOMPASS_STORE_FILE`、`MISTCOMPASS_STORE_PASSWORD`、`MISTCOMPASS_KEY_ALIAS`、`MISTCOMPASS_KEY_PASSWORD` 注入。

---

## 四、界面预览

| 首启条款确认 | 定位主控（双模） | 动态轨迹 | 应用与隐私 |
| :---: | :---: | :---: | :---: |
| ![首启条款](docs/images/test_consent_countdown.png) | ![定位主控](docs/images/ui_tab_location.png) | ![动态轨迹](docs/images/ui_tab_route.png) | ![应用与隐私](docs/images/ui_tab_apps.png) |

| 地图选点（OSM） | 应用选择器 | 关于与许可 |
| :---: | :---: | :---: |
| ![地图选点](docs/images/ui_map_picker.png) | ![应用选择器](docs/images/ui_app_picker.png) | ![关于与许可](docs/images/ui_about.png) |

---

## 五、开源许可与第三方声明

- 源代码遵循 **GNU General Public License v3.0 only（[`GPL-3.0-only`](./LICENSE)）**。
- 第三方开源组件、地图数据署名及视觉素材生成声明详见 [`THIRD_PARTY_NOTICES.md`](./THIRD_PARTY_NOTICES.md)。
- 安全漏洞请参照 [`SECURITY.md`](./SECURITY.md) 私下报告；贡献代码请先阅读 [`CONTRIBUTING.md`](./CONTRIBUTING.md)。
