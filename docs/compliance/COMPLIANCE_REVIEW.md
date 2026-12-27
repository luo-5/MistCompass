# 全面合规审查报告（COMPLIANCE_REVIEW）

> **重要声明：本审查报告仅基于公开法律法规与技术资料进行合规梳理与风险提示，不构成正式法律意见。对外公开发布、推广或商业化前，建议咨询执业律师。**
> **审查对象：** `MistCompass` 开源仓库根目录（方案 B 落地后版本）
> **审查日期：** 2026-12-27

---

## 一、审查结论总览

| 领域 | 风险等级 | 现状摘要 | 处置状态 |
| --- | --- | --- | --- |
| 1. 刑事与行政法律风险（刑法 285/286 条等） | **中（可控但需严守红线）** | 已落实方案 B：纯免费开源、文案全面中性化、`stripMockFlags` 默认关闭、硬编码 `RestrictedPackages`（20 个包名）在 Hook 与 UI 双层强制排除 | **已整改并经用户确认** |
| 2. 测绘与地图合规（GCJ-02 / BD-09 转换、底图显示） | **中** | 代码含公开流传的 GCJ-02 / BD-09 ↔ WGS-84 数学近似公式；`map_picker.html` 默认 OSM 且已补充左下角底图来源与 ODbL 署名 | **已由用户确认保留**（注明研究用途、非测绘精度） |
| 3. 第三方服务条款（地图瓦片与 OSM 政策） | **低（已彻底整改）** | 已按用户确认的**选项 A** 彻底移除硬编码的高德内部瓦片 URL，默认使用 **OSM（WGS-84）** 并补充独立 UA 与署名，提供可选多套“自定义 HTTPS 瓦片模板”由用户自行填写，并由 `MapTileValidator` 与 DNS/重定向校验防 SSRF | **已整改闭环（零商业地图 ToS 风险）** |
| 4. 个人信息保护（《个保法》最小化与隐私披露） | **低** | 零后端服务器、零遥测；全部新增权限（`SYSTEM_ALERT_WINDOW`、录制用定位权限、`POST_NOTIFICATIONS`）均为严格按需申请；`DebugControlProvider` 默认关闭且受 `SHELL`/`ROOT` UID + 同意 + 私有开关三重门禁保护；`PRIVACY.md` 如实披露全部权限与本地存储 | 已整改；合规闭环 |
| 5. 知识产权与商标合规 | **低** | 大肥鱼素材已 100% 彻底清除（含 Git 历史），换为原创矢量与已声明的 8 张 AI 辅助生成 `.webp` 配图；第三方库均为 Apache-2.0 / EPL-1.0 兼容 `GPL-3.0-only`；正式定名 `MistCompass` 无冲突 | 已整改闭环 |
| 6. 发布平台与备案要求 | **低** | 仅于 GitHub 开源分发源码与调试 APK，不上架国内商业应用商店，遵守 GitHub AUP；提醒勿将敏感包适配写入仓库 | 已说明 |

---

## 二、分领域详细审查

### 1. 刑事与行政法律风险（方案 B 落地评估）
- **依据**：《中华人民共和国刑法》第 285 条第 3 款（提供侵入、非法控制计算机信息系统程序、工具罪）、第 286 条（破坏计算机信息系统罪）、《反电信网络诈骗法》《网络安全法》《治安管理处罚法》《反不正当竞争法》。
- **现状与整改**：
  - 本项目**永久免费、纯开源**，不做收费版、不做闭源“防检测插件”，从根本上切断营利黑灰产链条；
  - 彻底清除“防检测”“防拉回”“高德/百度/微信稳定出点”等对抗性措辞，改为中性开发测试与隐私研究表述；
  - 原“抹除模拟标志”改名为“保持原生 Location 对象标记”并**默认关闭**；
  - 新增 `RestrictedPackages.kt`（含单元测试与「关于」页离线清单展示），对钉钉、企业微信、飞书、国家反诈中心、交管 12123、个人所得税、滴滴/美团/蜂鸟/达达骑手端、步道乐跑/学习通/今日校园、支付宝/云闪付及主流银行（工行/招行/建行/农行）共 20 个核心敏感包名，在 Hook 核心层（含全局模式）与 UI 层同步硬性跳过。
- **重要提示**：**免责声明和开源层的排除清单都不能 100% 免除刑事责任**，其核心作用在于落实技术防滥用措施、降低民事/不正当竞争风险并充分证明作者的主观善意。维护者日后**严禁**对任何“去限制版”提供支持、严禁收费、严禁在 Issue/群组中指导他人绕过特定应用风控。

### 2. 测绘与地图合规
- **依据**：《中华人民共和国测绘法》《地图管理条例》。
- **现状与风险**：
  - `CoordinateConverter.kt`、`GeoToolbox.kt` 及 `map_picker.html` 包含公开数学近似公式（GCJ-02 / BD-09 ↔ WGS-84）。在国内公开传播高精度纠偏工具存在一定监管灰色地带，但公开学术近似公式已广泛存在于开源社区。
  - `map_picker.html` 未内置测绘局审图号（因未接入商业官方地图 SDK）。
- **处置结论（已由用户确认）**：
  - 保留公开近似公式并已在文档及免责声明中明确标注“仅作研究参考、非测绘级精度”，不用于测绘或导航用途。

### 3. 第三方服务条款（高风险项）
- **高德直连瓦片 URL（`webrd0X.is.autonavi.com`）——【已按选项 A 彻底消除】**：
  - 用户最终选定**选项 A**：彻底删除源码与 HTML 中硬编码的高德内部瓦片地址；地图选点默认底图改为 **OpenStreetMap（WGS-84）**，并将第二个按钮改造为“自定义源（可选）”，仅当用户主动输入合法授权的 `https://.../{z}/{x}/{y}.png` 模板并选择坐标系后才加载自定义瓦片。
- **OpenStreetMap（`tile.openstreetmap.org`）——【低风险】**：
  - 已遵循 OSM Tile Usage Policy：在 `MapPickerActivity.kt` 配置明确自定义 User-Agent（不伪装浏览器），并在 `map_picker.html` 左下角永久展示 `© OpenStreetMap contributors (ODbL)` 署名，在 `DISCLAIMER.md` 禁止批量抓取缓存。

### 4. 个人信息保护（《个人信息保护法》）
- **权限最小化与导出组件审查**：
  - `INTERNET`：仅 `MapPickerActivity` 使用，无其他联网请求；自定义瓦片模板与运行期瓦片请求由 `MapTileValidator` 及 DNS 公网 IP + 重定向校验强制限制为外部安全 `https://` 地址，阻断本地环回、私网 IPv4/IPv6 与 30x 跳转探测；
  - `ACCESS_MOCK_LOCATION` / `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_SPECIAL_USE` / `POST_NOTIFICATIONS` / 可选 Root `appops`：仅在独立模式或悬浮摇杆前台服务中本地运行，不上传任何数据；
  - `SYSTEM_ALERT_WINDOW`：仅在用户主动启用可选悬浮摇杆时按需申请；
  - `ACCESS_FINE_LOCATION` / `ACCESS_COARSE_LOCATION` / `FOREGROUND_SERVICE_LOCATION`：仅在用户主动点击「开始录制真实轨迹」时按需申请，模拟开启时自动互斥禁止录制，不申请后台定位权限；
  - `QUERY_ALL_PACKAGES`：作为支持按应用分发的调试工具，列举已安装应用、查询单应用生效原因与过滤 `RestrictedPackages` 确属核心功能必需，且仅在本地内存处理不上传；
  - 导出组件：`MistCompassTileService` 受系统权限 `BIND_QUICK_SETTINGS_TILE` 保护；`DebugControlProvider` 默认关闭且强制校验调用方为本机 `SHELL_UID (2000)` / `ROOT_UID (0)` + 已完成首启同意 + 用户手动开启私有开关三重门禁；`data_extraction_rules.xml` 已禁止云备份与换机迁移。
- **配置与日志风险**：
  - 独立模式配置存放在 `MODE_PRIVATE` 私有文件 `mistcompass_standalone_config`；仅在激活 LSPosed 时同步写入 `MODE_WORLD_READABLE` 文件 `mistcompass_location_config`（LSPosed 跨进程机制要求），已在 `PRIVACY.md` 如实披露；
  - `XposedBridge.log` 仅在本地记录且已加 5 秒节流，已在 `PRIVACY.md` 与 Issue 模板提醒用户上传日志前脱敏。

### 5. 知识产权与大肥鱼零残留校验
- 所有第三方“大肥鱼 / Whale-chan”位图、GIF 与代码引用已在 `git init` 前彻底删除，原仓库无关目录未带入；
- 新 UI 采用原创矢量 + 8 张 AI 辅助生成并经作者筛选编排的 `.webp` 配图（12-14 五张 + 12-25 三张），已在 `THIRD_PARTY_NOTICES.md` 如实披露；
- 全部依赖与 `GPL-3.0-only` 兼容（详见 `PROVENANCE_AUDIT.md`）。

### 6. 发布平台与 APP 备案
- GitHub 开源仓库遵守 GitHub Acceptable Use Policies；
- 工信部 APP 备案主要针对在国内互联网上架分发的移动互联网应用程序商店及商业主体；个人在 GitHub 以源码和开源调试 Release 形式发布且不向国内应用商店上架时，通常不触发商业商店备案要求，但仍须严格遵守前述内容合规与禁令条款。
