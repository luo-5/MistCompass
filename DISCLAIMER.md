# 免责声明 / Disclaimer

> **项目名称：** MistCompass（晨雾罗盘）
> **版权方 / 维护者：** `luo-5`（GitHub: https://github.com/luo-5/MistCompass ）
> **最后更新：** 2026-12-27
> **适用范围：** 本项目全部已发布及未发布版本，包括源代码、安装包（APK）、文档、图片及其他资源。
>
> 本声明以简体中文版本为准，英文版本仅供参考。

---

## 中文版

### 〇、阅读须知

在下载、编译、安装、复制、修改、分发或以任何方式使用本项目（以下简称“本项目”或“本软件”）前，请您务必仔细阅读并充分理解本声明全部内容，**尤其是以加粗形式标示的免除或限制责任、内置限制及禁止用途条款**。

**您一旦以任何方式获取或使用本项目，即视为您已年满 18 周岁、具备完全民事行为能力，并已阅读、理解且同意本声明的全部条款。如不同意，请立即停止使用并删除本项目的全部副本。**

未满 18 周岁或不具备完全民事行为能力的人士，严禁使用本项目。

---

### 一、项目性质与开源许可

1. 本项目是一个**个人开发、永久免费、纯开源、非商业性的技术研究项目**，采用**双模架构**运行于 Android 设备：
   - **独立模式（默认，免 LSPosed、免重启）**：通过 Android 标准 `LocationManager` 测试位置接口与前台服务（支持 Root 自动 `appops` 授权或免 Root 开发者选项授权）进行定点与路线调试；
   - **LSPosed 增强模式（可选，需 Root 与 LSPosed 框架）**：用于研究 Android 系统框架层位置服务（`LocationManagerService` / `LocationProviderManager`）、按应用分发、Wi-Fi 与基站位置隐私隔离机制及坐标系转换等技术。
2. 本项目的**设计目的**仅限于：
   - Android 位置服务架构与框架机制的学习与研究；
   - 开发者对自有或已获明确授权的应用进行基于位置功能的开发、调试、路线仿真与兼容性测试；
   - 在合法前提下，探索和保护用户个人的位置隐私。
3. 本项目与 Google LLC、任何设备制造商、LSPosed / Xposed 项目、高德（AutoNavi）、OpenStreetMap 基金会、任何地图服务商或任何第三方应用之间**均不存在隶属、合作、授权、背书或赞助关系**。
4. 本项目源代码依照 **GNU General Public License v3.0 only（GPL-3.0-only）** 发布，完整文本见仓库中的 [`LICENSE`](./LICENSE) 文件。本声明是对许可证的补充，不限制许可证赋予您的权利；如二者冲突，在冲突范围内以许可证为准。

### 二、内置合规防滥用机制（敏感应用排除清单）

1. 为防止本软件被滥用于违法违规场景，本项目在源代码及编译产物中**硬编码内置了 20 项敏感应用排除清单**，涵盖常见考勤打卡与企业办公、政务监管与反诈交管、网约车与出行司机/乘客端、外卖/跑腿/快递骑手端、校园跑与校园考勤、主流银行与金融支付等敏感应用。
2. 在 LSPosed 增强模式的 Hook 核心层（**包括“全局模式”与手动输入包名**）及应用选择器界面中，遇到该清单内的应用包名或对应 UID，本软件将**强制放行真实位置与原始网络信息，不对其施加位置模拟**。
3. **您不得利用本软件的开源特性，通过修改源码、反编译、重打包等方式移除、绕过或弱化该排除清单用于任何违法违规目的，亦不得以“去限制版”“防检测版”“定制版”等名义对外分发或牟利。**

### 三、“按原样”提供，不作任何担保

**本项目按“现状”（AS IS）及“现有”（AS AVAILABLE）提供，不附带任何明示或默示的担保**，包括但不限于：

- 适销性、特定用途适用性、所有权及不侵权的担保；
- 软件无错误、无缺陷、无中断，或缺陷必将被修复的担保；
- 与任何设备、Android 版本、厂商 ROM、内核、Root 方案（Magisk / KernelSU / APatch 等）、LSPosed 版本或第三方应用兼容的担保；
- **模拟位置、坐标转换（GCJ-02 / BD-09 / WGS-84）、轨迹插值、速度与航向等数据准确、连续、稳定的担保；**
- **本软件不会被任何应用、系统或服务端风控识别或限制的担保；**
- 本项目会持续维护、更新或提供技术支持的担保。

**本项目可能随时变更、暂停或终止，恕不另行通知。**

### 四、责任限制

**在适用法律允许的最大范围内，本项目的作者、贡献者及维护者（以下统称“本项目方”）在任何情况下均不对因以下原因引起或与之相关的任何直接、间接、偶然、特殊、惩罚性或后果性损害承担责任**，无论基于合同、侵权（含过失）、严格责任或其他法律理论，亦无论本项目方是否已被告知该等损害的可能性：

1. 使用、无法使用或误用本软件；
2. 系统崩溃、无法开机（“卡开机”/“变砖”）、通话或移动网络异常、发热、耗电或性能下降；
3. 数据丢失、损坏或泄露；
4. **第三方账号被警告、限制、封禁、注销，或被追究违约、行政及赔偿责任；**
5. **因位置信息不真实导致的考勤、出行、导航、紧急救援、安全监护、保险理赔、交易等方面的任何损失或后果；**
6. 设备保修失效，或运营商、厂商拒绝提供服务；
7. 经济损失、利润损失、业务中断或商誉损失；
8. **用户因违反法律法规、第三方服务条款或本声明而承担的任何民事、行政或刑事责任；**
9. 第三方组件、第三方服务或非官方渠道分发的修改版本所导致的任何后果。

如适用法律不允许排除或限制某些责任，则本项目方的责任应在该法律允许的最小范围内承担。

### 五、使用风险提示

使用本项目前，请您充分知悉并自行评估以下风险：

1. **系统级修改风险：** 独立模式仅在应用自身进程内调用 Android 标准测试定位接口；但当您主动启用 **LSPosed 增强模式** 时，模块需要 Root 权限及 LSPosed 框架，并会注入 `system_server`（Android 系统核心进程）以及可选的 `com.android.phone`（电话进程）。**代码缺陷、版本不兼容或与其他模块冲突均可能导致系统反复重启、无法开机、通话或网络异常。** 请事先掌握通过 LSPosed 管理器、Root 管理器安全模式或 Recovery 禁用模块的方法，并**自行备份重要数据**。
2. **Root 与框架风险：** 获取 Root、解锁 Bootloader、安装 LSPosed 等操作本身可能导致保修失效、系统安全性降低、支付/DRM/厂商安全服务不可用。相关操作不属于本项目范围，风险由您自行承担。
3. **紧急与人身安全风险（务必阅读）：**
   - 启用位置模拟期间（尤其是**全局模式**），设备上报的位置可能**不是您的真实位置**。
   - 这可能影响紧急呼叫与紧急定位、“查找设备”、家人/儿童安全守护、跌倒/事故检测、车载与导航等依赖真实位置的功能，**在紧急情况下可能延误救援，危及人身安全。**
   - **请勿在驾驶、骑行、航行、登山、户外探险等需要真实位置的场景中启用本软件；遇到紧急情况，请立即关闭模拟并口头向救援人员说明真实位置。**
4. **定位隔离副作用：** Wi-Fi 与基站位置隐私隔离功能可能影响目标应用获取周边网络列表或导致依赖网络辅助定位的功能异常。
5. **第三方检测与账号风险：** 各类应用与服务端均可能通过多种技术手段识别位置模拟环境。**本软件无法保证不被识别，因使用本软件导致的账号处罚、服务终止或违约追责，由您自行承担。**
6. **坐标精度风险：** GCJ-02、BD-09 与 WGS-84 之间的转换基于公开算法近似计算，存在固有误差。**请勿将本软件输出的坐标用于测绘、导航、工程、司法证据或任何对位置精度有要求的场合。**
7. **可选高级功能风险：** 悬浮摇杆、真实轨迹录制及本机 ADB 调试控制均默认关闭且仅在您主动授权/开启后运行；开启本机 ADB 调试接口仅限本机 `shell`/`root` 在受控开发测试设备上使用，用完请及时关闭。

### 六、合法合规使用与禁止用途

1. 您承诺仅将本项目用于本声明第一条所述的**合法、正当用途**，并严格遵守您所在国家或地区的全部法律法规。对于中华人民共和国境内用户，包括但不限于《中华人民共和国网络安全法》《中华人民共和国数据安全法》《中华人民共和国个人信息保护法》《中华人民共和国反电信网络诈骗法》《中华人民共和国反不正当竞争法》《中华人民共和国测绘法》《中华人民共和国治安管理处罚法》《中华人民共和国刑法》及《地图管理条例》等。
2. **严禁将本项目用于以下任何用途（包括但不限于）：**
   - **伪造考勤、打卡、签到、巡检、外勤轨迹，或在劳动用工、学业考核、在线考试中弄虚作假；**
   - **在网约车、外卖、快递、跑腿、货运、共享出行等平台伪造位置或轨迹，以骗取订单、补贴、奖励或规避平台规则；**
   - **伪造或干扰健康码、行程核验、电子围栏、社区矫正、取保候审、监视居住、电子监管等依法设立的位置核验或监管措施；**
   - 规避无人机、航空、航海等领域的禁飞区、限航区或地理围栏；
   - 在社交、婚恋、交友类应用中伪造位置实施欺诈、骚扰、跟踪、诱骗等行为；
   - **实施或协助实施电信网络诈骗、赌博、洗钱、虚假交易、骗取保险理赔等违法犯罪活动，或为其提供技术支持；**
   - 批量注册、养号、刷单、刷量、薅羊毛、虚假引流、操纵评价等破坏网络生态与市场秩序的行为；
   - 在游戏中利用虚拟位置获取不正当利益，或破坏游戏公平性；
   - 规避、破解或干扰第三方应用的安全机制、风控机制、反作弊机制、地域限制或数字版权管理（DRM）；
   - 跟踪、监视他人，或在他人不知情、未明确同意的情况下在其设备上安装、配置或使用本软件；
   - 其他违反法律法规、公序良俗或第三方服务条款，以及危害国家安全、社会公共利益或他人合法权益的行为。
3. **本软件中的“保持原生 Location 对象标记”“Wi-Fi/基站位置隐私隔离”等技术选项，仅供研究 Android 位置服务内部对象属性及在自有受控测试环境中验证定位逻辑之用，绝不得用于欺骗依法或依约需要核验真实位置的系统或服务。**
4. **本项目方不对用户的具体使用行为进行审查或控制，亦无从知晓用户的具体用途。用户因违法违规使用本项目所产生的一切民事、行政及刑事法律责任与后果，均由用户本人独立承担，与本项目方无关。** 如本项目方因用户的违法违规行为遭受任何索赔、行政处罚或损失，用户应承担全部赔偿责任。
5. 本项目方明确反对任何违法违规用途，**不提供任何针对特定商业应用的适配、答疑或技术支持**。如发现本项目被用于违法犯罪活动，本项目方保留依法配合有权机关调查的权利。

### 七、地图服务与第三方内容

1. 地图选点功能默认加载 **OpenStreetMap** 瓦片服务（`tile.openstreetmap.org`，地图数据 © OpenStreetMap contributors，依据 ODbL 1.0 许可提供）；此外，您可自行输入合法授权的自定义 HTTPS 瓦片服务 URL 模板。本软件不内置任何未获授权的第三方商业地图瓦片地址。
2. **上述地图瓦片、数据及商标的所有权利归其各自权利人所有。本项目未与上述服务商签订任何授权或合作协议，不对地图服务的可用性、准确性、合规性及持续性作出任何保证。**
3. 使用地图功能时应遵守相应服务商的使用政策（如 OSM Tile Usage Policy）。**请勿利用本软件批量下载、缓存或抓取地图瓦片。**
4. 地图展示的行政区划、边界、地名等内容由第三方瓦片提供，**不代表本项目方的立场**。
5. 如任何权利人认为本项目对其服务、数据或商标的使用不当，请按第十二条联系我们，核实后将及时处理或移除。

### 八、隐私与数据说明

1. **本项目方不运营任何后端服务器，本软件不内置任何统计、广告、崩溃上报或遥测 SDK，不会主动收集、上传或出售您的个人信息。**
2. 本软件权限与本地数据处理详见 [`PRIVACY.md`](./PRIVACY.md)。
3. 在 GitHub Issues 或公开渠道提交日志、截图时，请自行脱敏其中的坐标、包名、设备标识等个人信息。

### 九、第三方组件与美术素材

1. 第三方开源软件库及版权声明详见 [`THIRD_PARTY_NOTICES.md`](./THIRD_PARTY_NOTICES.md)。
2. 本项目中的视觉图标与部分插画由项目作者（`luo-5`）原创绘制，或于 2026-12-14 及 2026-12-25 通过 AI 图像生成工具生成并经作者筛选编排（详见 `THIRD_PARTY_NOTICES.md`），不含任何第三方角色或受版权保护的他人作品。

### 十、分发渠道与衍生版本

1. **本项目的唯一官方发布渠道为：** `https://github.com/luo-5` 下对应官方开源仓库的源代码及 Releases 页面。
2. **本项目永久免费、纯开源。任何以本项目名义收费、售卖、付费激活、出售“去限制版”“防检测版”“定制版”或提供付费代操作的行为，均与本项目方无关，请谨防受骗。**
3. 因本软件运行于系统核心进程并具有极高权限，从非官方网盘、群组或第三方商店获取的安装包可能已被植入恶意代码，**使用非官方版本的风险由您自行承担**。
4. 您可在遵守 `GPL-3.0-only` 许可证的前提下修改和再分发本项目，**但衍生作品必须继续以 `GPL-3.0-only` 开源全部对应源码，独立承担全部法律责任，不得暗示由本项目方开发、认可或支持，并须保留本免责声明。**

### 十一、法律适用与可分割性

1. 本声明的订立、效力、解释及争议解决适用中华人民共和国法律（为本声明之目的，不包括香港特别行政区、澳门特别行政区及台湾地区法律），不包括其冲突法规则；您所在地强制性法律另有规定的，在该范围内适用当地法律。
2. 本声明任何条款被认定无效或不可执行的，不影响其余条款的效力；该条款应在可执行的最大限度内予以执行。
3. 本项目方未行使或延迟行使本声明项下任何权利，不构成对该权利的放弃。

### 十二、侵权通知与联系方式

如您认为本项目侵犯了您的合法权益，或需报告安全漏洞（请勿公开披露细节），请通过以下方式联系：

- GitHub 仓库 Issues：仅限非敏感技术反馈（不接受、不回答任何规避检测/考勤/风控相关咨询）；
- GitHub Security Advisory / 私下联系：`https://github.com/luo-5`（请随附身份证明、权属证明及具体说明，详见 [`SECURITY.md`](./SECURITY.md)）。

### 十三、声明修订

本项目方有权根据法律法规变化或项目发展需要随时修订本声明，修订版本发布于本项目仓库后即生效。历史版本可通过仓库提交记录查阅。

---

## English Version (For Reference Only)

> In case of any inconsistency between the Chinese and English versions, the Chinese version shall prevail.

### 0. Notice
By downloading, compiling, installing, modifying, distributing, or otherwise using this Project ("Software"), **you confirm that you are at least 18 years old with full civil capacity and agree to all terms of this Disclaimer. If you do not agree, stop using it immediately and delete all copies.**

### 1. Nature & License
1. A **personal, permanently free, purely open-source, non-commercial research project** with a **dual-mode Android architecture**: a default **Standalone Mode** (no LSPosed/reboot required, using Android's standard `LocationManager` TestProvider API via Root `appops` or Developer Options) and an optional **LSPosed Enhanced Mode** (requiring Root + LSPosed) for studying the Android location framework, network-based location privacy isolation, and coordinate systems.
2. Not affiliated with Google LLC, any device OEM, LSPosed/Xposed, AutoNavi, the OpenStreetMap Foundation, or any third-party app.
3. Source code is licensed under **GNU General Public License v3.0 only (`GPL-3.0-only`)** (`Copyright (C) 2026 luo-5`); see [`LICENSE`](./LICENSE).

### 2. Built-in Anti-Abuse Restriction List
The Software includes a **hardcoded exclusion list** covering sensitive applications (work/campus attendance, government/anti-fraud/traffic supervision, ride-hailing/food delivery/courier apps, banking and payment apps). In both hook core logic (including Global Mode) and the UI app picker, listed packages are **strictly bypassed and receive genuine system location and network data**. **Modifying or redistributing the Software to bypass this restriction for unlawful purposes or commercial gain is strictly prohibited.**

### 3. No Warranty & Limitation of Liability
**PROVIDED "AS IS" AND "AS AVAILABLE" WITHOUT ANY WARRANTY.** To the maximum extent permitted by law, the author and contributors shall not be liable for any direct, indirect, incidental, special, punitive, or consequential damages, including bootloops, device bricking, data loss, **account bans, consequences in attendance, navigation, emergency rescue, insurance, or any civil, administrative, or criminal liability arising from user misuse.**

### 4. Risks & Prohibited Uses
- **System Risk:** Standalone Mode uses standard Android TestProvider APIs in app space; enabling optional **LSPosed Enhanced Mode** injects into `system_server` and optionally `com.android.phone`, where bugs may cause bootloops or call/network issues. Back up data and know how to disable LSPosed modules.
- **Emergency Safety:** Simulated location (especially in Global Mode) affects emergency calls, Find My Device, and navigation. **Never enable while driving, cycling, sailing, hiking, or in emergencies.**
- **Prohibited Uses:** Strictly forbidden for attendance/exam/check-in fraud, ride-hailing/delivery order fraud, evading health codes/electronic fences/judicial supervision, bypassing drone geofences, telecom fraud, gambling, money laundering, insurance fraud, game cheating, stalking, or bypassing security/risk controls. **The Project provides no support for bypassing any third-party app detection and reserves the right to cooperate with competent authorities.**

### 5. Privacy, Maps & Governing Law
See [`PRIVACY.md`](./PRIVACY.md) and [`THIRD_PARTY_NOTICES.md`](./THIRD_PARTY_NOTICES.md). Governed by the laws of the People's Republic of China (excluding Hong Kong SAR, Macao SAR, and Taiwan region), without regard to conflict-of-law rules.
