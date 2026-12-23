# Portfolio App — Obsidian Glass UI 设计交付包

本设计包包含面向 **Figma 导入** 与 **Coding AI（Cursor / Claude Code / Gemini / Windsurf）直接读码实现** 的完整设计资产，严格保留现有 App 的全部功能与数据字段，仅重构 UI 视觉与 UX 信息层级。

## 文件清单

| 文件名 | 用途 | 适用场景 |
| :--- | :--- | :--- |
| `01_design_preview.html` | 高保真交互设计画板（含标注模式、隐私脱敏、红绿切换） | 浏览器预览；Figma 插件 **`html.to.design`** 一键转可编辑 Figma 图层；直接喂给 AI 还原样式 |
| `02_artboard_portfolio.svg` | 「我的组合」分层矢量稿（所有模块按 Figma 图层语义命名） | **直接拖入 Figma 画布**，所有卡片、文字、弧线、渐变均可直接编辑 |
| `03_artboard_family_assets.svg` | 「家庭资产」分层矢量稿（含发光环形图精确路径） | **直接拖入 Figma 画布** 编辑 |
| `04_design_tokens.json` | W3C / Figma Tokens Studio 标准设计变量 | 导入 Figma **Tokens Studio** 插件；或让 AI 生成 `Color.kt` / `Theme.kt` |
| `05_ui_component_tree_for_ai.json` | 完整结构化组件树与 Compose 参数映射 | 直接喂给 Coding AI 逐模块实现 Jetpack Compose 代码 |

---

## 推荐工作流 1：直接导入 Figma 编辑

1. **最快方式（带 Auto Layout）**：在 Figma 安装免费插件 `html.to.design`，把 `01_design_preview.html` 导入（或本地起静态服务导入），即可生成完整可编辑的 Figma Frame。
2. **原生零插件方式**：直接将 `02_artboard_portfolio.svg` 与 `03_artboard_family_assets.svg` 拖进 Figma 画布，左侧图层树已按 `HeroNetWorthCard`、`HoldingsSection`、`GlowingDonutChart`、`FloatingGlassBottomNav` 等语义分好组。
3. **导入色板与字号变量**：在 Figma 使用 `Tokens Studio for Figma` 导入 `04_design_tokens.json`。

---

## 推荐工作流 2：直接喂给 Coding AI（Jetpack Compose 实现）

把整个文件夹放入你的项目根目录（如 `docs/design/`），在 Cursor / Claude Code 中直接发送以下提示词：

```text
请读取 docs/design/04_design_tokens.json、docs/design/05_ui_component_tree_for_ai.json 以及 docs/design/01_design_preview.html。
要求：
1. 严格保持现有 ViewModel、数据模型和业务逻辑不变，不要新增未要求的功能模块；
2. 先根据 04_design_tokens.json 更新主题配色（Obsidian Glass 深色科技风格）与等宽金融数字样式（fontFeatureSettings = "tnum"）；
3. 封装通用的 AmbientAuroraBackground、LiquidGlassCard（使用 dev.chrisbanes.haze:haze 实现毛玻璃，低版本优雅降级）以及 FloatingGlassBottomNav；
4. 按照 05_ui_component_tree_for_ai.json 重构「我的组合」页（合并持仓卡片、压缩已实现盈亏为单行 + ⓘ 提示、紧凑化风险预警条、统一新闻流合卡）；
5. 重构「家庭资产」页（优化 3 列指标间距、用 Compose Canvas 重绘发光环形图 + 居中总资产 + 下方结构化图例条）。
```
