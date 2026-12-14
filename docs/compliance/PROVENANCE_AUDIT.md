# 代码与资源来源审计报告（PROVENANCE_AUDIT）

> **审计对象**：`MistCompass` 开源仓库全部源码、HTML/JS、资源文件与构建依赖
> **目标许可证**：`GPL-3.0-only`（`Copyright (C) 2026 luo-5`）
> **审计日期**：2026-12-14

## 1. 审计结论摘要

- **原创源码**：项目全部 Kotlin 源码（`config/`、`hook/`、`ui/`、`util/` 及单元测试）与 `assets/map_picker.html` 均为本项目独立编写，**未复制或直接引用** FakeLocation、GPS Setter、HMA 或任何闭源模块代码；`map_picker.html` 为原创 HTML5 Canvas 瓦片渲染器，未内嵌 Leaflet、OpenLayers 等第三方前端库。
- **公共数学公式（GCJ-02 ↔ WGS-84）**：`util/CoordinateConverter.kt` 及 `map_picker.html` 中采用行业公开流传的 Krasovsky-1940 椭球正算公式与不动点迭代反算（常见开源参考如 MIT 许可的 `eviltransform` / `coordtransform`）。MIT 与 `GPL-3.0-only` 完全兼容，已在 `THIRD_PARTY_NOTICES.md` 中作出说明。
- **第三方二进制/美术素材**：原“大肥鱼 / Whale-chan”相关位图、GIF 与代码已**100% 彻底移除**（在 `git init` 首次提交前完成），替换为原创矢量资源及 5 张 AI 生成并经本项目作者筛选编排的原创配图（已在 `THIRD_PARTY_NOTICES.md` 如实披露）。
- **构建依赖**：全部编译期与运行时依赖均为 Apache-2.0（与 `GPL-3.0-only` 兼容）；JUnit 为 EPL-1.0 且仅用于 `testImplementation`（不打包进发布 APK）。
- **地图瓦片服务合规**：仅默认加载 `tile.openstreetmap.org`（已遵循 OSM Tile Usage Policy 补充可见署名与独立 User-Agent），并**已按合规选项 A 彻底移除高德内部瓦片硬编码 URL**，改为可选的“用户自定义 HTTPS 瓦片模板”。

---

## 2. 逐文件 / 组件审计明细表

| 文件 / 组件 | 来源性质 | 原许可证 | 可否免授权并入 `GPL-3.0-only` | 已履行义务 / 处置措施 |
| --- | --- | --- | --- | --- |
| `hook/SystemLocationHook.kt` | 本项目原创 | `GPL-3.0-only` | 是（原创） | 添加 SPDX 头与版权声明；仅 `compileOnly` 调用 Xposed API 82 |
| `hook/LocationHooker.kt` | 本项目原创（面向 Android 10–16 系统服务反射） | `GPL-3.0-only` | 是（原创） | 添加 SPDX 头与版权声明；未复制任何第三方 Hook 模块源码 |
| `hook/WifiHooker.kt` / `CellHooker.kt` | 本项目原创 | `GPL-3.0-only` | 是（原创） | 添加 SPDX 头与版权声明；阶段 5 中性化文案 |
| `hook/PackageUidResolver.kt` | 本项目原创 | `GPL-3.0-only` | 是（原创） | 添加 SPDX 头与版权声明 |
| `config/ConfigManager.kt` / `FavoriteLocationStore.kt` / `RestrictedPackages.kt` | 本项目原创 | `GPL-3.0-only` | 是（原创） | 添加 SPDX 头；默认坐标均为公开城市地标；内置 20 项核实敏感应用包名 |
| `service/StandaloneLocationService.kt` | 本项目原创（Android 标准 TestProvider 前台服务） | `GPL-3.0-only` | 是（原创） | 添加 SPDX 头；使用 `FOREGROUND_SERVICE_SPECIAL_USE` 与通知栏停止同步 |
| `ui/MainActivity.kt` / `MapPickerActivity.kt` / `AppPickerDialog.kt` / `FavoritesDialog.kt` / `ConsentDialog.kt` / `AboutActivity.kt` | 本项目原创 | `GPL-3.0-only` | 是（原创） | 添加 SPDX 头；移除原 `WhaleCompanion` 引用；内置离线条款与清单弹窗 |
| `ui/StatusCompanion.kt` | 本项目原创（替代原 `WhaleCompanion.kt`） | `GPL-3.0-only` | 是（原创） | 纯原创轻量单次属性动画与矢量状态切换 |
| `util/SafeReflection.kt` / `util/RootShellHelper.kt` / `util/MapTileValidator.kt` | 本项目原创 | `GPL-3.0-only` | 是（原创） | 添加 SPDX 头与版权声明；Root 仅调用标准 `appops` 命令 |
| `util/CoordinateConverter.kt` & `CoordinateConverterTest.kt` | 本项目原创结构 + 公开 GCJ-02/WGS-84 近似数学公式 | 自研 + 公开近似公式（常见 MIT 实现同源） | 是（MIT 与 GPL-3.0 兼容） | 在 `THIRD_PARTY_NOTICES.md` 说明公式公开来源与误差属性 |
| `assets/map_picker.html` | 本项目原创 HTML5 Canvas 瓦片渲染器 | `GPL-3.0-only` | 是（原创） | 未内嵌 Leaflet/OpenLayers 等任何第三方 JS 库；补全底图署名 |
| `res/drawable/*.xml`、`mipmap-anydpi-v26/*.xml` | 本项目原创矢量 XML 与渐变形状 | `GPL-3.0-only` | 是（原创） | 自行绘制的几何矢量路径 |
| `res/drawable-nodpi/{bg_main_mist.jpg, img_brand_compass.png, img_card_*.png}` | AI 图像生成工具生成，由本项目作者筛选、去背景裁剪与编排 | 原创/AI 辅助生成 | 是 | 在 `THIRD_PARTY_NOTICES.md` 如实披露工具、日期与用途 |
| `de.robv.android.xposed:api:82` | 第三方编译期 API（`compileOnly`） | Apache-2.0 | 是（Apache-2.0 与 GPL-3.0 兼容） | 未将二进制打包进 APK；在 `THIRD_PARTY_NOTICES.md` 署名 |
| `androidx.core:core-ktx:1.13.1`、`androidx.appcompat:appcompat:1.7.0`、`androidx.constraintlayout:constraintlayout:2.1.4`、`androidx.recyclerview:recyclerview:1.3.2` | Google AndroidX | Apache-2.0 | 是（与 GPL-3.0 兼容） | 在 `THIRD_PARTY_NOTICES.md` 列出版权与 Apache-2.0 |
| `com.google.android.material:material:1.12.0` | Material Components for Android | Apache-2.0 | 是（与 GPL-3.0 兼容） | 在 `THIRD_PARTY_NOTICES.md` 列出版权与 Apache-2.0 |
| `org.jetbrains.kotlin:kotlin-stdlib` (2.0.21) | JetBrains Kotlin | Apache-2.0 | 是（与 GPL-3.0 兼容） | 在 `THIRD_PARTY_NOTICES.md` 列出版权与 Apache-2.0 |
| `junit:junit:4.13.2` | JUnit (`testImplementation`) | EPL-1.0 | 是（仅测试，不随 APK 分发） | 在 `THIRD_PARTY_NOTICES.md` 说明 |
| `tile.openstreetmap.org`（运行期动态加载） | OpenStreetMap 瓦片服务 | ODbL 1.0 + OSM Tile Usage Policy | 运行期动态加载（非打包） | 已补全可见署名、独立 User-Agent 与禁止批量抓取说明 |
| 自定义 HTTPS 瓦片模板（可选，用户自行输入） | 用户自行配置的合法瓦片源 | 取决于用户所填服务条款 | 运行期动态加载（无硬编码） | 原高德硬编码 URL 已彻底删除，零第三方 ToS 风险 |
