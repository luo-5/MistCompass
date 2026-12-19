# 贡献指南 / Contributing Guidelines

感谢您关注并愿意参与本开源项目！在提交 Issue 或 Pull Request 前，请仔细阅读以下准则。

## 一、开源许可与原创性要求

1. 本项目采用 **GNU General Public License v3.0 only（`GPL-3.0-only`）**。
2. 所有提交的代码、文档及资源必须是**您本人原创**，或来自**明确与 `GPL-3.0-only` 兼容的开源项目**且完整保留原版权与许可声明。**严禁提交闭源二进制、未授权第三方素材或来历不明的算法片段。**
3. 新增 `.kt` 源码文件须在文件顶部包含：
   ```kotlin
   // SPDX-License-Identifier: GPL-3.0-only
   ```

## 二、禁止提交的内容（合规红线）

本项目仅服务于 Android 位置服务研究、开发调试及个人合规位置隐私探索。**下列提交将被直接拒绝并关闭：**

1. **任何旨在绕过、削弱或移除内置敏感应用排除清单（`RestrictedPackages`）的功能、开关或配置；**
2. **任何针对特定商业应用（考勤打卡、网约车、外卖/快递骑手、校园打卡、政务监管、游戏反作弊等）的风控对抗、特征伪装或绕过适配代码；**
3. 任何遥测、广告、统计追踪或未披露的联网接口。

欢迎提交：
- 系统框架（Android 10–16+）兼容性改进、稳定性修复及空指针防护；
- **合理补充受合规保护的敏感应用包名至 `RestrictedPackages`；**
- 单元测试、界面无障碍与多语言翻译优化。

## 三、开发与提交规范

1. 在本地运行单元测试与编译（建议分配 >= 2 GB 可用内存）：
   - Windows：`.\gradlew.bat testDebugUnitTest assembleDebug`
   - Linux / macOS：`./gradlew testDebugUnitTest assembleDebug`
   - 地图选点 JS 校验：`node scripts/test_map_picker.mjs`
2. 公开提交日志、截图前请务必脱敏真实坐标、设备序列号及个人隐私信息。
