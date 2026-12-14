# 开源发布进度记录（GOAL_PROGRESS）

> **当前状态**：阶段 1–7 全部完成，已正式公开仓库并发布 `v0.0.1` Release  
> **最后更新**：2026-12-14

## 已锁定用户决策
- **项目名称**：`MistCompass`（晨雾罗盘，`io.github.luo5.mistcompass`，`v0.0.1`）；同步已保留私有占位仓库 `luo-5/OrbitPin`。
- **许可证**：`GPL-3.0-only`；**版权署名**：`Copyright (C) 2026 luo-5`
- **架构选择**：**路线 1（双模版）**——默认独立模式（免 LSPosed、免重启）+ 可选 LSPosed 增强模式。
- **合规整改**：**选项 A**——默认 OSM（WGS-84），彻底移除商业地图硬编码 URL，改为可选自定义 HTTPS 瓦片模板（由 `MapTileValidator` 阻断本地环回地址）；保留 GCJ-02 近似转换（仅研究参考）；内置 **20 项** 核实包名的敏感应用排除清单。

---

## 阶段完成总览
- [x] **阶段 1–5**：独立工程、原创晨雾青岚 UI + P1–P5 配图（含 `img_brand_compass.png` 透明裁切精修）、`GPL-3.0-only` 与 SPDX 头、完整双语条款体系、`ConsentDialog`（首启强制 3 秒倒计时 + 手打「我同意」）、20 项 `RestrictedPackages` 及关于页离线清单展示、合规审查 `COMPLIANCE_REVIEW.md`（高风险项清零）。
- [x] **阶段 6（双模改造 + 深度优化 + 真机全链路实测）**：
  - [x] 实现 `WorkMode.STANDALONE / LSPOSED`、`RootShellHelper`、`StandaloneLocationService`（含通知栏「停止」实时 UI 广播同步、热重载、动态轨迹通知坐标刷新、零弃用警告）；
  - [x] 优化 `StatusCompanion` 轻量单次动画与 `routeTicker` 按需刷新，解决空闲耗电与 `uiautomator` 阻塞；
  - [x] 优化 `map_picker.html`（无干扰网格、自动重试与点击重试胶囊、无障碍与触控目标适配）及 `MapTileValidator`（覆盖 `[::1]`、`127.*`、`localhost` 拦截）；
  - [x] 单元测试扩充至 **18 项全部通过**，`assembleDebug` / `assembleRelease` 实现 **0 警告**通过，`apksigner` 正式签名验证通过；
  - [x] 真机（Samsung SCV42 / Android 14）深度回归全部通过，7 张终版界面截图已更新并验收（详见 `docs/TEST_REPORT.md`）。
- [x] **阶段 7（GitHub 正式发布）**：
  - [x] 整理为无隐私痕迹的单次 `v0.0.1` 干净提交历史；
  - [x] 公开仓库 `https://github.com/luo-5/MistCompass`，配置项目描述与 Topics；
  - [x] 创建标签 `v0.0.1` 并发布正式 GitHub Release（上传正式签名 Release APK 与 `SHA256SUMS.txt`）。
