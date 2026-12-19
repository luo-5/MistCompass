# MistCompass v0.0.1 真机回归测试报告（TEST_REPORT）

> **测试日期：** 2026-12-14  
> **测试版本：** `v0.0.1`（`versionCode = 1`，`io.github.luo5.mistcompass`，XML + ViewBinding，支持 Android 10–15）  
> **测试真机：** Samsung Galaxy S10+（SCV42 / `beyond2qltekdi`，Android 14 / API 34，`1440×3040`，ADB 序列号已脱敏）  
> **说明：** 以下为首版发布期真机回归记录；2026-12 代码评审修复后的自动化单测与 JS/CDP 回归记录见主控评审文档（LSPosed 增强模式真机注入、`LocationHooker` 主动推送与 `StandaloneLocationService` 权限撤销等需在真实 Android/LSPosed 设备进一步复测）。

---

## 一、编译、静态检查与单元测试

| 检查项 | 命令 / 工具 | 结果 |
| --- | --- | --- |
| 单元测试（Debug & Release） | `.\gradlew.bat test --no-daemon` | **PASS**（4 个测试类共 **18 项测试，0 失败**：`ConfigManagerTest` 4、`RestrictedPackagesTest` 3、`CoordinateConverterTest` 7、`MapTileValidatorTest` 4） |
| Debug & Release 完整编译 | `.\gradlew.bat assembleDebug assembleRelease --no-daemon` | **PASS**（Kotlin **0 警告**，R8 代码混淆压缩与资源缩减通过，`lintVitalRelease` 0 错误） |
| 正式签名验证 | `apksigner.bat verify --print-certs` | **PASS**（Signer DN: `CN=luo-5, OU=MistCompass, O=luo-5, L=CN, ST=CN, C=CN`，证书 SHA-256 `b6f4acc1...35389b96`） |

---

## 二、真机全链路功能回归记录

| 编号 | 测试项目 | 验证步骤与实测现象 | 结果 |
| --- | --- | --- | --- |
| T1 | **首次启动同意弹窗（唯一一次）** | 备份并移除 `mistcompass_consent_prefs.xml` 后冷启动：强制展示不可取消弹窗；`KEYCODE_BACK` 拦截不关闭；3 秒倒计时内输入框与 `请阅读（3）` 按钮禁用且高对比可读；3 秒后恢复为 `确认并继续`（未输入“我同意”前保持禁用）；恢复同意状态后重启不再弹出 | **PASS** |
| T2 | **默认配置与合规初态** | 清空独立配置冷启动：默认工作模式 `独立模式(免LSPosed)`、总开关关闭、`保持原生 Location 对象标记` 默认关闭、顶部状态胶囊显示 `独立模式 · 就绪` 与 `独立全局调试` | **PASS** |
| T3 | **无模拟位置权限优雅降级（免 Root 引导）** | 将 `appops` 置为 `default` 后开启开关并保存：`StandaloneLocationService` 不拉起、无崩溃，顶部状态保持 `独立模式 · 就绪`，界面引导用户前往「开发者选项 → 选择模拟位置信息应用」授权 | **PASS** |
| T4 | **独立模式定点注入（GPS + Network）** | 授予 `android:mock_location allow` 后保存：`StandaloneLocationService` 以 `FOREGROUND_SERVICE_SPECIAL_USE` (`types=40000000`, `isForeground=true`) 启动；`dumpsys location` 实测收到 `Location[gps 39.907401,116.391234 hAcc=14.78 ... mock {satellites=11}]` 及 `Location[network 39.907406,116.391231 ... mock]`（北京天安门 WGS-84 精确转换）；主界面同步显示 `独立模式 · 运行中` 与 `定点模式` | **PASS** |
| T5 | **通知栏「停止」实时 UI 双向同步** | 在主界面前台状态触发 `StandaloneLocationService.ACTION_STOP`：前台服务立即退出、销毁 TestProvider，同时通过 `ACTION_STATE_CHANGED` 广播将 `MainActivity` 总开关自动复位为关闭、顶部状态同步回 `独立模式 · 就绪` 与 `已关闭` | **PASS** |
| T6 | **后台动态轨迹保活与推进** | 开启轨迹移动（默认上海东方明珠 → 陆家嘴中心绿地，步行 1.4 m/s）并保存，按 `KEYCODE_HOME` 切回桌面：`dumpsys location` 实测 `t=0` 为 `31.241635, 121.495338 (vel=1.44, bear=133.59°)`，`t=+5s` 推进至 `31.241597, 121.495403 (vel=1.42, bear=133.59°)`，后台稳定运行；停止后彻底清理 | **PASS** |
| T7 | **应用页、选择器与排除清单（20 项）** | 「应用」Tab 顶部清晰提示独立模式范围说明；应用选择器正常加载已安装应用列表；「关于」页新增离线弹窗完整展示分类后的 **20 项** 内置敏感应用排除清单；仓库地址支持下划线点击跳转/复制 | **PASS** |
| T8 | **地图选点（OSM 默认 + 自定义源校验）** | `MapPickerActivity` 默认加载 `tile.openstreetmap.org`（WGS-84），左下角无遮挡显示 `Z15 · OSM` 与 `© OpenStreetMap contributors (ODbL)`；网络超时时画布保持干净辅助网格并在顶部居中展示可点击「底图加载失败 · 点击重试」胶囊；`MapTileValidator` 单元测试已覆盖阻止 `http://`、`localhost`、`127.*`、`[::1]` 等不安全模板 | **PASS** |
| T9 | **UI 空闲性能与稳定性** | 移除 `StatusCompanion` 无限动画与 `routeTicker` 非活跃空转后，`uiautomator dump` 全程秒级响应；全程检查 `logcat -d -s AndroidRuntime:E` 为 **0 崩溃 / 0 异常**；测试结束清理所有手机临时文件并恢复休眠策略 | **PASS** |

---

## 三、视觉验收截图

所有截图均于终版正式签名 Release APK 真机实测采集并人工逐张核验（确认零第三方素材残留、零品牌徽标方底、零遮挡截断）：

- 首启同意弹窗（倒计时高对比态）：[`docs/images/test_consent_countdown.png`](./images/test_consent_countdown.png)
- 定位主控（双模切换）：[`docs/images/ui_tab_location.png`](./images/ui_tab_location.png)
- 轨迹仿真：[`docs/images/ui_tab_route.png`](./images/ui_tab_route.png)
- 应用范围与隐私隔离：[`docs/images/ui_tab_apps.png`](./images/ui_tab_apps.png)
- 应用选择器：[`docs/images/ui_app_picker.png`](./images/ui_app_picker.png)
- 地图选点（OSM 与重试胶囊）：[`docs/images/ui_map_picker.png`](./images/ui_map_picker.png)
- 关于与开源许可（含 20 项排除清单入口）：[`docs/images/ui_about.png`](./images/ui_about.png)
