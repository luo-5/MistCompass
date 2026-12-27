# 第三方开源组件、数据与素材声明（THIRD_PARTY_NOTICES）

本项目源代码以 **GNU General Public License v3.0 only（GPL-3.0-only）** 发布，版权归 `Copyright (C) 2026 luo-5` 所有。
本项目包含、引用或使用以下第三方开源组件、公开算法、地图数据及美术资源，其各自权利归原权利人所有：

---

## 1. 第三方开源软件与库

| 组件 | 版权方 / 来源 | 许可证 | 说明 |
| --- | --- | --- | --- |
| Xposed Bridge API (`de.robv.android.xposed:api:82`) | rovo89 / Xposed | Apache-2.0 | 仅 `compileOnly` 编译期引用，不打包入 APK |
| AndroidX Core KTX (`androidx.core:core-ktx:1.13.1`) | The Android Open Source Project | Apache-2.0 | Android Jetpack 基础库 |
| AndroidX AppCompat (`androidx.appcompat:appcompat:1.7.0`) | The Android Open Source Project | Apache-2.0 | Android 兼容库 |
| AndroidX RecyclerView (`androidx.recyclerview:recyclerview:1.3.2`) | The Android Open Source Project | Apache-2.0 | 列表组件 |
| Material Components for Android (`com.google.android.material:material:1.12.0`) | Google LLC | Apache-2.0 | Material Design 3 组件 |
| Kotlin Standard Library (2.0.21) | JetBrains s.r.o. | Apache-2.0 | Kotlin 标准库 |
| Android JSON (com.vaadin.external.google:android-json:0.0.20131108.vaadin1) | Android Open Source Project | Apache-2.0 | 仅用于本地单元测试，不打包入 APK |
| JUnit 4 (`junit:junit:4.13.2`) | JUnit Team | EPL-1.0 | 仅用于本地单元测试，不打包入 APK |

---

## 2. 公开数学算法说明

- **GCJ-02 / BD-09 与 WGS-84 坐标转换**：`CoordinateConverter.kt`、`GeoToolbox.kt` 及 `assets/map_picker.html` 中的正向加偏（Krasovsky 1940 椭球近似参数、百度极坐标近似变换）及不动点迭代反算，基于公开学术与技术社区流传的数学近似模型（业界同类开源实现包括 MIT 许可的 `eviltransform`、`coordtransform` 等）。该转换仅用于教学研究与近似坐标参考，不保证测绘级精度。
- **Geohash 编解码**：`GeoToolbox.kt` 中的 Geohash 编解码遵循 Gustavo Niemeyer 2008 年公开的公有领域（Public Domain）位交错编码规范，为本项目纯 Kotlin 原创实现。

---

## 3. 地图瓦片与地理数据署名

- **OpenStreetMap**：地图选点界面默认通过网络动态加载 `tile.openstreetmap.org`。地图数据 © OpenStreetMap contributors，依据 **Open Database License (ODbL)** 提供，并遵循 OpenStreetMap Foundation Tile Usage Policy。
- **自定义瓦片源（可选）**：若用户在地图选点中自行配置第三方 HTTPS 瓦片模板，其数据版权、服务条款合规性及合法授权由用户自行核实与遵守。

---

## 4. 美术素材生成与编排声明

以下位图资源使用 **AI 图像生成工具（Gemini / Antigravity `image-generator`）** 生成，并由本项目作者（`luo-5`）完成提示词设计、视觉筛选、透明背景抠图与界面编排：

**2026-12-14 生成：**
- `app/src/main/res/drawable-nodpi/bg_main_mist.webp`（主界面背景）
- `app/src/main/res/drawable-nodpi/img_brand_compass.webp`（顶部品牌罗盘徽章）
- `app/src/main/res/drawable-nodpi/img_card_location.webp`（定位设置卡插画）
- `app/src/main/res/drawable-nodpi/img_card_route.webp`（动态轨迹卡插画）
- `app/src/main/res/drawable-nodpi/img_card_privacy.webp`（应用与隐私卡插画）

**2026-12-25 生成：**
- `app/src/main/res/drawable-nodpi/img_empty_state.webp`（收藏夹与应用选择器空状态插画）
- `app/src/main/res/drawable-nodpi/img_companion_badge.webp`（悬浮状态罗盘伴侣闲置态徽章）
- `app/src/main/res/drawable-nodpi/img_companion_badge_active.webp`（悬浮状态罗盘伴侣活跃态徽章）

其余矢量 XML 图标与界面布局均为本项目原创设计。
