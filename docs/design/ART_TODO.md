# 美术素材生成与接入清单（ART_TODO）

> **额度策略**：图像生成每 5 小时约有 5 张额度。第 1 轮已生成并接入 P1–P5（共 5 张）；P6–P7 当前保持原创矢量占位，App 已可完整编译运行，待额度恢复后直接说“继续补图”即可补齐。
> **提示词规范**：无文字、无水印、无商标 Logo、现代极简扁平矢量质感插画、晨雾青岚（Teal `#0F766E` / `#14B8A6` + 浅雾白 `#F0FDFA` + 琥珀点缀 `#F59E0B`）配色、严禁出现任何动物/鱼类/食物等第三方 IP 元素。

| 优先级 | 用途 | 目标文件 | 建议尺寸 / 格式 | 状态 | 生图提示词 |
| --- | --- | --- | --- | --- | --- |
| P1 | 顶部品牌罗盘徽章（自适应图标保留三层矢量） | `app/src/main/res/drawable-nodpi/img_brand_compass.png` | 384x384 PNG 透明底 | **已生成并接入**（2026-12-14） | Minimalist modern Android app icon emblem of a sleek geometric satellite compass and thin orbital ring, mist teal #0F766E and bright cyan #14B8A6 gradient with warm amber #F59E0B center dot, flat vector style, no text, no watermark. |
| P2 | 主界面柔和抽象拓扑背景 | `app/src/main/res/drawable-nodpi/bg_main_mist.jpg` | 1080x1920 JPG | **已生成并接入**（2026-12-14） | Abstract minimalist topographic contour lines and soft mist gradient background, very light mint white #F0FDFA fading smoothly to pale mist teal #CCFBF1, subtle geometric elevation waves, no text, no watermark. |
| P3 | Tab 1 定位设置卡插画 | `app/src/main/res/drawable-nodpi/img_card_location.png` | 384x384 PNG 透明底 | **已生成并接入**（2026-12-14） | Minimalist flat vector illustration of a modern geometric map pin hovering above concentric radar rings, mist teal #0F766E #14B8A6 and warm amber #F59E0B accent, isolated on white background, no text, no watermark. |
| P4 | Tab 2 动态轨迹卡插画 | `app/src/main/res/drawable-nodpi/img_card_route.png` | 384x384 PNG 透明底 | **已生成并接入**（2026-12-14） | Minimalist flat vector illustration of a smooth curved navigation path connecting two geometric waypoints with a sleek directional arrow, mist teal #0F766E #14B8A6 and amber #F59E0B, no text, no watermark. |
| P5 | Tab 3 应用与隐私防护卡插画 | `app/src/main/res/drawable-nodpi/img_card_privacy.png` | 384x384 PNG 透明底 | **已生成并接入**（2026-12-14） | Minimalist flat vector illustration of a sleek geometric shield protecting a stylized satellite signal wave, mist teal #0F766E #14B8A6 and slate gray, no text, no watermark. |
| P6 | 弹窗空状态插画（当前矢量 `ic_empty_state.xml` 占位） | `app/src/main/res/drawable-nodpi/img_empty_state.png` | 384x384 PNG 透明底 | **待生成**（下轮补图） | Minimalist flat vector illustration of an open clean geometric compass dial resting calmly with soft cloud curves, light mist teal #CCFBF1 and #0F766E, peaceful minimal empty state graphic, no text, no watermark, no animals. |
| P7 | 悬浮状态罗盘伴侣静态图（当前矢量 `ic_companion_idle/active.xml` 占位） | `app/src/main/res/drawable-nodpi/img_companion_badge.png` | 256x256 PNG 透明底 | **待生成**（下轮补图） | Minimalist geometric cute glowing compass orb with tiny orbital satellite ring, soft mist teal #14B8A6 and warm amber #F59E0B core, clean flat vector badge, no face, no animals, no text, no watermark. |
