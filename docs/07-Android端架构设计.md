# 07 · Android 端架构设计（V1.0，已实现并编译通过）

> 状态：**已按本稿实现并通过本机编译验证**（2026-12-21）。源码在仓库 `android/`，已构建的 debug APK 在 `dist/app-debug.apk`（`com.pfapp.portfolio`，versionName 1.0.0，minSdk 26 / targetSdk 35）。验证结果：`:app:assembleDebug` 成功；`:app:testDebugUnitTest` 26 个用例全绿（3 个测试类）。契约基线：后端 v1.0.0（`docs/openapi.json`，18 个接口 / 30 个 schema）。页面元素与字段的对应见 `03-功能说明.md` 末尾，接口细节见 `05-接口契约.md`。
> 阅读顺序建议：先看 §1–§3 与 §14（十条不变量），再看 §16「实现落地记录（as-built）」——那里写了最终文件清单、与设计稿的偏差、以及一条命令复现构建的方法。§4/§11/§12 已按最终代码改写。

## 1. 客户端定位与范围

- 形态：**单用户自用客户端**，对接用户自己部署的后端（手机与服务器在同一局域网，或服务器有公网地址）。无登录/注册页；v1.28.0 起服务器地址与访问凭证随安装包内置（构建时写入 `BuildConfig`），设置页不再要求用户填写，只保留「测试连接」自检。
- 设计蓝本：用户提供的首页设计稿（我的组合 / 底部导航：组合・体检・AI 诊断・设置）。
- 用户已拍板、**客户端必须遵守**的三条：
  1. **今日盈亏按市场分行展示，永不相加**（A 股行显示 CNY 金额，美股行显示 USD 金额）；
  2. 单只债券不做（没有债券类型页面、没有债券详情）；
  3. AI 报告第一版不做（「AI 诊断」Tab 只放占位页）。

### V1.0 页面范围

| 页面/弹层 | 说明 | 对应接口 |
| :--- | :--- | :--- |
| 组合（首页 Tab） | 组合筛选条、深色总资产卡、持仓列表、添加持仓入口、下拉刷新 | overview / summary / refresh / market/refresh |
| 体检（Tab） | 健康分环、预警列表、四组分布（自绘环形图）、单组合历史净值曲线（自绘折线） | overview / summary / snapshots |
| AI 诊断（Tab） | 占位页（V1.1 再做） | 无 |
| 设置（Tab） | 服务连接（内置地址/凭证只读）、测试连接、展示币种、涨跌配色、刷新全部行情、清除缓存、关于 | healthz / market/status / market/refresh |
| 添加持仓（底部弹层） | 选组合 → 搜索标的 → 填数量/成本 → 提交 | assets/search / POST holdings |
| 持仓详情 | 看标的与盈亏、改数量/成本、删持仓、改行业分类 | assets/{key} / PUT・DELETE holdings / PATCH assets |
| 组合管理 | 新建、改名/改基准币种、删除 | portfolios POST/PATCH/DELETE |
| 引导态 | 首次启动未配置服务器 / Token 失效 → 跳设置页 | — |

**明确不做**：注册登录、推送通知、交易/行情详情页、K 线、AI 报告流式对话、多语言、平板适配、深色模式（V1 只做浅色主题，但颜色全部走 `MaterialTheme.colorScheme` 与自定义 token，便于后补）。

## 2. 技术选型

原则：**少依赖、版本保守、AI 易写对**。本环境无法编译，所以不引入可有可无的三方库。

| 项 | 选择 | 版本 | 理由 |
| :--- | :--- | :--- | :--- |
| 语言 | Kotlin | 2.0.21 | Compose 编译器插件随 Kotlin 版本走 |
| UI | Jetpack Compose + Material 3 | BOM 2024.12.01 | 设计稿是卡片式列表 + 少量自绘图形，Compose 合适 |
| 架构 | UDF（单向数据流）+ MVVM | — | ViewModel 持有 `StateFlow<UiState>`，UI 只读状态、只发事件 |
| 导航 | Navigation Compose | 2.8.5 | 底部 4 Tab + 5 个二级路由，字符串路由足够 |
| DI | Hilt（KSP） | 2.52 | 标准方案；模块少，`@Singleton` 手写也容易改 |
| 网络 | Retrofit + OkHttp + kotlinx.serialization | 2.11.0 / 4.12.0 / 1.7.3 | Retrofit 2.11 自带 `converter-kotlinx-serialization`，不用第三方转换器 |
| 本地存储 | DataStore Preferences（配置）+ Room（响应缓存） | 1.1.1 / 2.6.1 | 配置是几个标量；缓存是「key → 原始 JSON」，一张表 |
| Token 存储 | EncryptedSharedPreferences（`androidx.security:security-crypto:1.1.0-alpha06`） | — | 封装在 `TokenStore` 接口后面，想换实现只改一个类；若嫌 alpha 库麻烦可直接用 DataStore（自用可接受，需知情） |
| 图表 | **不引库，Compose Canvas 自绘**：环形图 + 折线图各约 100 行 | — | 零依赖风险，颜色/空态/交互完全可控 |
| 构建 | AGP 8.7.3 + Gradle 8.9 + JDK 17 + Version Catalog | — | AGP 8.7 支持 compileSdk 35、要求 Gradle ≥ 8.9、JDK 17 |
| SDK | compileSdk 35 / targetSdk 35 / minSdk 26 | — | minSdk 26 可直接用 `java.time`，不需要 desugaring |
| 测试 | JUnit4 + kotlinx-coroutines-test + Turbine + MockWebServer | — | 纯 JVM 单测，不依赖模拟器 |

应用 ID：`com.pfapp.portfolio`（占位，正式发布前可改；改名成本 = 改 `namespace`/`applicationId` + 移动源码目录）。

### 2.1 `gradle/libs.versions.toml`（骨架）

```toml
[versions]
agp = "8.7.3"
kotlin = "2.0.21"
ksp = "2.0.21-1.0.28"
hilt = "2.52"
composeBom = "2024.12.01"
activityCompose = "1.9.3"
lifecycle = "2.8.7"
navigation = "2.8.5"
coreKtx = "1.15.0"
datastore = "1.1.1"
room = "2.6.1"
retrofit = "2.11.0"
okhttp = "4.12.0"
kotlinxSerialization = "1.7.3"
coroutines = "1.9.0"

[libraries]
# compose-bom / ui / ui-graphics / ui-tooling-preview / material3 / material-icons-extended
# activity-compose / lifecycle-runtime-compose / lifecycle-viewmodel-compose / navigation-compose
# hilt-android, hilt-compiler(ksp), hilt-navigation-compose
# retrofit, okhttp, okhttp-logging-interceptor, converter-kotlinx-serialization, kotlinx-serialization-json
# datastore-preferences, room-runtime, room-ktx, room-compiler(ksp)
# coroutines-android, coroutines-test, turbine, mockwebserver, junit

[plugins]
android-application = { id = "com.android.application", version.ref = "agp" }
kotlin-android = { id = "org.jetbrains.kotlin.android", version.ref = "kotlin" }
kotlin-compose = { id = "org.jetbrains.kotlin.plugin.compose", version.ref = "kotlin" }
kotlin-serialization = { id = "org.jetbrains.kotlin.plugin.serialization", version.ref = "kotlin" }
ksp = { id = "com.google.devtools.ksp", version.ref = "ksp" }
hilt = { id = "com.google.dagger.hilt.android", version.ref = "hilt" }
```

Gradle 关键配置：`compileOptions` / `kotlinOptions.jvmTarget = 17`；`buildFeatures { compose = true }`；`kotlinx.serialization` 插件必须启用；Room schema 目录用 `ksp { arg("room.schemaLocation", ...) }` 或 `exportSchema = false`（V1 缓存库不需要迁移，`exportSchema = false`）。Maven 仓库：`google()`、`mavenCentral()`。

### 2.2 AndroidManifest 要点

- `INTERNET` 权限。
- **允许明文 HTTP**：后端默认 `http://`，需 `android:usesCleartextTraffic="true"`（自用可接受；若上公网，应换成 `networkSecurityConfig` 只放行自有域名/局域网段）。
- `MainActivity`：`android:exported="true"`，`theme` 用 `Theme.Material3.Light.NoActionBar` 的桥接主题；`android:windowSoftInputMode="adjustResize"`。
- `@HiltAndroidApp class PortfolioApp : Application()`，Manifest `android:name=".PortfolioApp"`。
- 不开 `android:allowBackup` 之外的额外权限；不需要相机/定位/存储权限。

## 3. 总体架构

```
┌───────────────────────────── UI 层（feature/*/XxxScreen.kt）─────────────────────────────┐
│  Compose Screen：只读 UiState、发送 UiEvent（onSelectPortfolio / onRefresh / onAddHolding…） │
│  通用组件：AmountText  PnLText  MarketBadge  EmptyState  ErrorBanner  WarningCard  DonutChart  │
└───────────────────────────────────────▲──────────────────────────┬──────────────────────────┘
                          StateFlow<UiState>                  uiEvent / 直接调 VM 方法
┌───────────────────────────────────────┴──────────────────────────▼──────────────────────────┐
│                   表现层 ViewModel（feature/*/XxxViewModel.kt，@HiltViewModel）              │
│  持有 UiState；调 Repository；管理轮询循环；把 AppError 映射成 UiMessage；发一次性事件(Snackbar)  │
└───────────────────────────────────────▲──────────────────────────┬──────────────────────────┘
                                    suspend 调用 / 返回 Result
┌───────────────────────────────────────┴──────────────────────────▼──────────────────────────┐
│  domain/repository 接口（PortfolioRepository / AssetRepository / MarketRepository）           │
│  domain/model 纯数据类（Overview / PortfolioSummary / Holding / Health / Allocation …）       │
└───────────────────────────────────────▲──────────────────────────┬──────────────────────────┘
┌───────────────────────────────────────┴──────────────────────────▼──────────────────────────┐
│ data 层                                                                                       │
│  api/PortfolioApi.kt（Retrofit）  dto/*Dto.kt（与 openapi 同名）  mapper/DtoMappers.kt        │
│  repository/*RepositoryImpl.kt：请求成功→写缓存；网络失败→读缓存并标记 fromCache              │
│  local/CacheDatabase.kt（Room：cached_payload 一张表）  settings/SettingsStore.kt(DataStore)   │
│  settings/TokenStore.kt(EncryptedSharedPreferences)                                            │
│  network/AuthInterceptor（加 Bearer） DynamicBaseUrlInterceptor（运行时改服务器） AuthEventBus  │
└───────────────────────────────────────────────────────────────────────────────────────────────┘
```

**分层硬规则**

1. **单模块** `:app`。代价是包内可见性约束靠自觉，收益是构建配置最少、AI 不容易写错依赖。代码量超过 ~80 个文件再考虑拆 `:core:network` / `:feature:*`。
2. UI 层**不碰 DTO、不碰 Retrofit、不碰 BigDecimal 运算**（只做格式化，格式化走 `core/format`）。
3. ViewModel 不直接 new Repository；通过 Hilt 注入接口。
4. Repository 是唯一允许同时接触网络与缓存的地方；**缓存策略写在 Repository 里，不写在 ViewModel 里**。
5. 没有 UseCase 层。V1 的业务逻辑 = 取数 + 组装 + 格式化，ViewModel 直接调 Repository 即可；出现跨仓库编排（如添加持仓后同时刷新 overview + summary）时再在 ViewModel 里组合。
6. 所有 suspend 函数在 `Dispatchers.IO`（Retrofit 的 suspend 自带切线程，Room 不带 → RepositoryImpl 里用 `withContext(ioDispatcher)`，`ioDispatcher` 通过 Hilt 注入便于测试）。

## 4. 包结构与文件清单（as-built）

实际共 **42 个 Kotlin 主源文件（约 5800 行）+ 3 个测试文件 + 1 个测试 JSON**，包名 `com.pfapp.portfolio`，全部在 `android/app/src/main/java/com/pfapp/portfolio/` 下：

```
android/
├── settings.gradle.kts / build.gradle.kts / gradle.properties / gradle/libs.versions.toml
├── gradlew / gradlew.bat / gradle/wrapper/{gradle-wrapper.jar, gradle-wrapper.properties}  ← Gradle 8.9，已生成
├── local.properties                     ← 本机 SDK 路径（机器专属，已 gitignore，不入库）
├── .gitignore                           ← 排除 build/ .gradle/ .kotlin/ .idea/ local.properties
└── app/
    ├── build.gradle.kts                 ← applicationId com.pfapp.portfolio；compileSdk 35 / minSdk 26 / targetSdk 35；jvmTarget 17
    ├── proguard-rules.pro
    └── src/
        ├── main/
        │   ├── AndroidManifest.xml      ← INTERNET + usesCleartextTraffic=true；application=.PortfolioApp；MainActivity adjustResize
        │   ├── res/values/{strings.xml(app_name=我的组合), themes.xml(Theme.PortfolioApp)}
        │   └── java/com/pfapp/portfolio/
        │       ├── PortfolioApp.kt                       @HiltAndroidApp
        │       ├── MainActivity.kt                       @AndroidEntryPoint；settings 驱动主题；setContent { PortfolioAppRoot() }
        │       ├── core/
        │       │   ├── AppViewModel.kt                   把 AuthEventBus 暴露给根 Composable
        │       │   ├── di/DiModules.kt                   AppModule / NetworkModule / DatabaseModule / RepositoryModule（合并为一个文件）
        │       │   ├── event/EventBus.kt                 AuthEventBus（401，2s 去重）+ DataChangeBus（写操作后通知首页/体检静默重载）
        │       │   ├── format/MoneyFormatter.kt          object MoneyFormatter + parsePositiveDecimal + sanitizeDecimalInput（纯函数）
        │       │   ├── network/AppError.kt               sealed class AppError : Exception + userMessage() + ErrorMapper
        │       │   ├── network/PortfolioApi.kt           Retrofit 接口，18 个方法（全部 suspend）
        │       │   ├── network/RuntimeConfig.kt          RuntimeConfig（@Volatile baseUrl/token）+ DynamicBaseUrlInterceptor + AuthInterceptor + normalizeBaseUrl
        │       │   ├── settings/SettingsStore.kt         DataStore("settings")：base_url / display_currency / red_up_green_down / selected_portfolio_id
        │       │   ├── settings/TokenStore.kt            EncryptedSharedPreferences("pfapp_secure")：api_token
        │       │   ├── settings/SettingsRepository.kt    合并两者 → StateFlow<AppSettings>；init 里同步 RuntimeConfig
        │       │   └── ui/
        │       │       ├── theme/Color.kt Theme.kt Type.kt   （LocalPnlColors + PortfolioTheme(redUpGreenDown)）
        │       │       └── components/Components.kt Charts.kt LineChart.kt
        │       │             （MarketBadge PnLText StatusChip FilterPill SegmentedTabs AppCard PageHeader SectionTitle
        │       │              EmptyState Banner ErrorFull ConfirmDialog InfoRow StaleTag formatClock
        │       │              DonutChart AllocationLegend SnapshotLineChart）
        │       ├── domain/
        │       │   ├── model/Models.kt                   全部领域模型（Fx MarketStatus TodayPnl Warning Health AllocationSlice Allocation
        │       │   │                                     HoldingBasic PortfolioBrief PortfolioInfo Overview PortfolioSummary SnapshotPoint
        │       │   │                                     AssetOption AssetDetail MarketRefreshResult MarketStatusSnapshot AppSettings Cached<T>）
        │       │   └── repository/Repositories.kt        PortfolioRepository / AssetRepository / MarketRepository 三个接口
        │       ├── data/
        │       │   ├── api/Dtos.kt                       @Serializable DTO（与 openapi schema 对应，全部字段带默认值）
        │       │   ├── mapper/DtoMappers.kt              DTO → domain（String → BigDecimal，时间 → Instant）
        │       │   ├── local/Cache.kt                    CacheDatabase(v1, exportSchema=false) / CachedPayloadEntity / CacheDao / PayloadCache
        │       │   └── repository/PortfolioRepositoryImpl.kt AssetAndMarketRepositories.kt
        │       ├── navigation/
        │       │   ├── Routes.kt                         路由常量与参数编码（Uri.encode）
        │       │   └── AppNavHost.kt                     PortfolioAppRoot：Scaffold + NavigationBar（仅 4 个 Tab）+ NavHost + 401 处理 + data_changed/toast 回传
        │       └── feature/
        │           ├── home/HomeViewModel.kt HomeScreen.kt            （含 SummaryHeroCard / HoldingCard / ChipBar / PickerSheet；30s 轮询）
        │           ├── health/HealthViewModel.kt HealthScreen.kt      （HealthScoreCard / ScoreRing / WarningCard / AllocationSection / SnapshotChartCard）
        │           ├── holdingadd/AddHoldingViewModel.kt AddHoldingScreen.kt
        │           ├── holdingdetail/HoldingDetailViewModel.kt HoldingDetailScreen.kt
        │           ├── asset/AssetDetailViewModel.kt AssetDetailScreen.kt
        │           ├── portfolio/PortfolioViewModel.kt PortfolioManageScreen.kt
        │           ├── settings/SettingsViewModel.kt SettingsScreen.kt
        │           └── aidiagnosis/AiDiagnosisPlaceholderScreen.kt
        └── test/
            ├── java/com/pfapp/portfolio/{MoneyFormatterTest, DtoMapperTest, ErrorMapperTest}.kt
            └── resources/sample_overview.json      ← 4 持仓测试样例（total 74384.20 等，见 §11）
```

## 5. 导航与页面

### 5.1 路由表（`Routes.kt`）

| 路由 | 类型 | 参数 | 说明 |
| :--- | :--- | :--- | :--- |
| `home` | 底部 Tab 0 | — | 我的组合（总资产卡下方含「组合体检」入口卡 → `health`） |
| `assets` | 底部 Tab 1 | — | 家庭资产总览（v2.0.0 起替换原「体检」Tab） |
| `ai` | 底部 Tab 2 | — | 占位（「先看看体检」→ `navigate("health")`） |
| `settings` | 底部 Tab 3 | — | 设置 |
| `health` | 二级页（v2.0.0 起） | — | 组合体检，左上角返回（`onBack`）；从首页体检卡进入 |
| `assets/detail` | 二级页 | — | 资产明细（分组卡片 + 投资只读 + 编辑弹层） |
| `assets/trend` | 二级页 | — | 净资产趋势（月度快照折线 + 列表） |
| `holding/{portfolioId}/{holdingId}` | 二级页 | 持仓主键 + 所属组合 | 持仓详情/编辑 |
| `portfolio/manage?portfolioId={id}` | 二级页 | 可空；空=新建 | 组合管理（预置设计为一个页面） |
| `addHolding?portfolioId={id}` | 二级页（全屏对话框样式） | 可空 | 添加持仓；为空时页内第一步先选组合 |
| `performance?portfolioId={id}` | 二级页（v1.10.0 起） | 可空；空=全部资产 | 收益走势（日/周/月/年 切换），首页总资产卡片点击进入 |
| `serverConfig` | 不使用（并入 settings） | — | — |

底部 Tab 用 `NavHost` 单层 + `saveState/restoreState`；二级页隐藏底部栏。`MainActivity` 从 `AuthEventBus` 收到 401 时 `navigate("settings")` 并 Snackbar「Token 已失效，请重新填写」。

### 5.2 组合 Tab（首页，对照设计稿）

自上而下：

1. **顶栏**：左「我的组合」；中「汇率 6.7038」浅灰胶囊（取响应 `fx.usd_cny`，来自任意 overview/summary）；右「● 盘中同步中」胶囊（`marketStatus.any { it.isOpen }`，否则「休市中」）；最右圆形 `+` 按钮。设计稿里汇率与状态在标题/卡片右侧，做成同一行两组 chip。
2. **组合筛选条**：横向滚动胶囊：`全部资产` + 各组合名（来自 overview.`portfolios[].name`）。选中项深色底白字（`#0C1321`），未选中浅灰底。选中项持久化到 `SettingsStore`（记住上次看的组合），若该组合已删除则回退「全部资产」。
3. **总资产卡**（`SummaryHeroCard`）：深海军蓝渐变 `#12182D → #1B2639`，圆角 24dp。
   - 第一行：`总资产净值 (USD)`（`display_currency` 放括号里）+ 右上角状态胶囊（同顶栏，绿点 `#6DE7B5`）。
   - 第二行：大数字 `67,161.71`（34sp Bold，`fontFeatureSettings = "tnum"`），带币种符号 `$`/`¥`。
   - 分割线后左右两栏：
     - 左栏「今日盈亏」：**逐市场一行**，数据源 `today_pnl[]`：`A股 +¥3,032.80（+1.66%）`、`美股 +$924.98（+1.74%）`，各自着色。**不出现合计行**。若当前展示币种与原币种不同，第二行小字显示折算值：`≈ +$448.10`（取 `amount_display`，当且仅当 `display_currency != todayPnl.currency` 时显示）。
     - 右栏「累计总收益」：`+68,410.20` 与 `(+16.4%)`（`+$`/`+¥` + `(+16.4%)`，小数位：total_pnl 2 位，total_pnl_pct 2 位）。
   - 空组合（`holdings` 为空、无 total）：卡片显示 `—`，副文案「还没有持仓」。
4. **持仓列表头**：`持仓标的 (4)` 与右侧 `最新价 / 盈亏`。
5. **持仓卡**（`HoldingCard`，白卡圆角 20dp，点击进 `holding/{portfolioId}/{holdingId}`）：
   - 第一行左：徽标（规则：`asset_type == "ETF"` → 紫底「ETF」；否则 `market == "US"` → 蓝底「US」；`CN` → 橙底「CN」）+ 粗体代码 `NVDA` + 灰字 `占比 28.5%`；
   - 第一行右：最新价 `$128.40`（按持仓 `currency` 加符号，2 位小数）；
   - 第二行左：`英伟达 · 150 股`（`name` · `quantity` 去尾零 + ` 股`）；若 `stale == true` 追加灰色小标签「旧价」；
   - 第二行右：`pnl_pct` 带符号着色（`+42.10%`）。
   - 注意：**首页「全部资产」视图的持仓是跨组合合并后的**（`id = null`），点进去不能编辑/删除单条持仓，只进标的详情（按 `symbol_key` 查 `GET /assets/{key}`），编辑请到具体组合里点。
6. **空态/引导**：
   - 无服务器/Token → 全屏引导「去设置」；
   - 无组合 → 空态 + 「新建组合」按钮（打开组合管理）；
   - 有组合无持仓 → 卡片下方空态 + 「添加第一笔持仓」；
   - 网络失败且有缓存 → 顶部黄条「网络不可用，显示 HH:mm 的缓存数据」+ 内容照常；
   - 网络失败且无缓存 → 全屏错误 + 重试按钮。
7. **添加持仓**：`+` 按钮。当前选中单组合则直接带 `portfolioId` 进 `addHolding`；当前是「全部资产」则先弹底部选择器选组合，再带 `portfolioId` 进入（后端 `POST /holdings` 必须挂在某个组合下）。
8. **下拉刷新**：`PullToRefreshBox`。全部资产 → `POST /market/refresh`（body `{}`）成功后重拉 overview；单组合 → `POST /portfolios/{id}/refresh?currency=` 直接返回新 summary，写缓存并更新 UI。刷新失败用 Snackbar 提示 `detail`。

### 5.3 体检 Tab

1. 顶部组合选择条（与首页同一状态：读 `SettingsStore` 的选中组合，「全部资产」对应 overview）。
2. 数据：全部资产取 `overview.health` / `overview.allocation`；单组合取 `summary.health` / `summary.allocation`。**与首页共用 Repository 与缓存 key**，切 Tab 不重新拉（除非缓存过期或下拉刷新）。
3. **健康分卡**：自绘 `ScoreRing`（Canvas 画 270° 圆弧，进度 = score/100，颜色按等级：A 绿/B 蓝/C 橙/D 红）；中心 `70`，右侧 `B · 良好`，下方一句「基于确定性规则计算，不构成投资建议」。`score == null`（空组合）显示 `—` + 「暂无持仓，无法体检」。
4. **预警列表**（`WarningCard`）：每条展示 `title`、`message`、右侧 `-12 分`；红灯左边条 `#E21E47`，黄灯 `#F5A524`。按后端顺序（红灯在前）。为空且 score 存在 → 「未触发任何预警」。
5. **资产分布**（`AllocationSection`）：`SegmentedTabs` 四组：按类型 / 按市场 / 按币种 / 按行业 → 自绘 `DonutChart` + 图例列表（label、weight%、value）。**环形图按 `value` 归一**（权重之和可能 99.99~100.01，文档 03 F-10 已注明）；以下降值排序（后端已排）。
6. **历史净值**（`SnapshotChartCard`，仅单组合显示）：区间 chips 30 天 / 90 天 / 180 天 → `GET /portfolios/{id}/snapshots?days=&currency=`。自绘折线（`pnl_pct` 或 `total_value` 二选一？**V1 画 `total_value`，副标注区间涨跌 `pnl_pct`**），点/拖动显示十字线与 tooltip（日期 + 市值 + 盈亏%）。`points` 为空 → 「暂无历史快照（每天 05:35 自动记录）」，按钮「立即记录今日快照」→ `POST /portfolios/{id}/snapshots` → 成功后可重新拉取；`points.size == 1` 只画一个点 + 提示「快照积累中」。
7. 下拉刷新同首页。

### 5.4 添加持仓页 `addHolding`

三个区块（单页，不需要多步向导）：

- **组合**：只读字段显示已选组合名（从参数带入；为空时顶部出一个下拉选择组合）。
- **搜索**：输入框。输入变化 300ms 防抖 → `GET /assets/search?q=&limit=20&with_quote=true`。结果行：徽标、`name`、`symbol_key`、`last_price`、`pct_chg`（带符号着色）。无结果 → 「没有找到，试试输入代码、中文名或拼音首字母」。请求失败 → 行内小字「搜索失败，点击重试」。选中后**收起结果、显示已选标的卡片**，可点「换一个」重选。
- **数量与成本**：两个 `OutlinedTextField`（`KeyboardType.Decimal`，只接受数字和小数点，最多 6 位小数）。实时校验：`BigDecimal(trim) > 0` 且 ≤ 1e12，否则禁用提交并显示错误。下方按需给出「已持有该标的，再次添加将合并数量并重算加权成本」提示（从当前 summary 的 `holdings` 里查到 `symbol_key` 判断）。
- **提交**：按钮 loading 期间禁用（`POST /holdings` 是合并语义、非幂等，**防抖必做**）。成功：Snackbar「已添加」/ `merged == true` 时「已合并到现有持仓」→ `savedStateHandle` 回传结果 → 返回首页并触发刷新。失败：展示 `detail` 原文（404/422 后端给的中文提示可直接展示）。
- 请求体：`HoldingCreate { symbol_key, quantity, avg_cost }`，数量/成本传**字符串**（`quantity.toPlainString()`）。

### 5.5 持仓详情页 `holding/{portfolioId}/{holdingId}`

数据来源：当前组合 summary 里按 `holdingId` 找到该持仓（Repository 可提供 `getHolding(portfolioId, holdingId)` 从缓存 summary 取，找不到再拉 summary）；同时调 `GET /assets/{symbol_key}` 取行业、行业来源、价格时间。

- 展示区：徽标 + 名称/代码、最新价（含 `price_ts` 本地时间与 `price_source`）、今日涨跌、持仓数量、成本价、市值、持仓盈亏（额与 %）、占比、行业（`sector_source == "manual"` 时加「已手动修正」标记）。
- 操作：
  - 「修改持仓」→ 弹层编辑 `quantity` / `avg_cost` → `PUT /portfolios/{portfolioId}/holdings/{holdingId}`，成功后刷新 summary。
  - 「修改行业」→ 对话框输入新行业（1–64 字符）→ `PATCH /assets/{symbol_key}` body `{sector}` → 刷新。**无「恢复自动分类」接口**，提示用户手动改回。
  - 「删除持仓」→ 二次确认（红色按钮）→ `DELETE ...`（204）→ 返回首页刷新。

### 5.6 组合管理 `portfolio/manage`

- 无 `portfolioId`：新建表单（名称 1–64 字符、基准币种 CNY/USD 二选一，默认 CNY）→ `POST /portfolios`。
- 有 `portfolioId`：改名/改基准币种 → `PATCH`；删除 → 红色确认弹窗（文案写明「将同时删除该组合的持仓与历史快照，不可恢复」）→ `DELETE`（204）→ 回首页，选中项回退「全部资产」。

### 5.7 设置 Tab

| 区块 | 内容 | 行为 |
| :--- | :--- | :--- |
| 服务器 | 只读展示内置地址（`BuildConfig.API_BASE_URL`，默认 `http://34.92.172.102:8000/`） | v1.28.0 起用户不可编辑；要换地址改 `android/local.properties` 的 `pf.apiBaseUrl` 后重新打包 |
| 访问凭证 | 只读展示「已内置 / 未内置」（`BuildConfig.API_TOKEN`） | Token 由构建机 `local.properties` 的 `pf.apiToken` 注入，不入库；轮换 Token 后需重新打包 |
| | 「测试连接」按钮 | ① `GET /healthz` 免鉴权：通=服务器在线；② `GET /api/v1/market/status` 带 Token：200=正常，401=Token 错误，其它=异常。三步结果分别提示 |
| 展示 | 展示币种 CNY / USD | 写 `SettingsStore.currency`；所有请求的 `currency` 参数跟随 |
| | 涨跌配色 红涨绿跌 / 绿涨红跌 | 写 `SettingsStore.redUpGreenDown`，默认红涨绿跌 |
| 数据 | 立即刷新全部行情 | `POST /market/refresh` body `{}` → Snackbar「已更新 6 个标的，汇率已更新」或失败列表 |
| | 清除本地缓存 | 清 Room 表 |
| 关于 | 版本号 `BuildConfig.VERSION_NAME`、当前连接的服务器、最近一次成功刷新时间 | 只读 |

401 处理：任何接口返回 401 → `AuthEventBus` 发事件 → 跳设置页 + Snackbar「登录已失效，请重新填写 Token」，错误只提示一次（同一时间透传多个 401 时去重 2 秒）。

### 5.8 AI 诊断占位页

居中图标 + 标题「AI 诊断」+ 正文「第一版暂不提供。后续版本将基于组合结构生成诊断建议（不构成投资建议）。」+ 次要按钮「先看看体检」→ 导航到二级页 `health`（可返回）。

### 5.9 收益走势页 `performance?portfolioId={id}`（v1.10.0 新增，v1.11.0 改为按持仓成本价）

- **入口**：首页顶部总资产卡片 `SummaryHeroCard` 整卡可点击（底部有「收益走势（日/周/月/年） ›」提示），传入 `state.selectedPortfolioId`；`null` = 全部资产。
- **布局**（`feature/performance/PerformanceScreen.kt`）：`PageHeader("收益走势")` → 组合名/「全部资产」+ 币种胶囊 → 固定标题「持仓收益率（按成本价）」+ 大号收益率 `range_return_pct`（`LocalPnlColors` 着色，按持仓成本价计的累计收益率）+ 「累计收益 `range_return`」→ `SegmentedTabs("日","周","月","年")` → 当前档位走势说明（最近交易日分时走势 / 近 1 周走势 / 近 1 月走势 / 近 1 年走势）→ `AppCard` 内图表 / 加载转圈 / 错误+重试 / 「暂无走势数据」→ 区间 `start_date → end_date` → 底部口径说明（收益率 =（持仓市值 + 已实现盈亏）÷ 持仓成本 − 1）。
- **图表**（`core/ui/components/ReturnRateChart.kt`，仿 `SnapshotLineChart` Canvas 自绘）：纵轴为 `return_pct`（相对成本价的累计收益率，0% 线 = 持平成本），线色按收益率正负取 `LocalPnlColors`；顶部显示选中点（或最新点）的 `label + return_pct + 市值`，左上/左下为最高/最低、底部首末 label；点按按 x 比例取最近点，再点取消选中。
- **状态**（`PerformanceViewModel`）：`SavedStateHandle["portfolioId"]`（空白视为全部资产）；等 `SettingsRepository.settings.loaded` 后按当前展示币种请求 `PortfolioRepository.performanceCurve(portfolioId, range, currency)`；默认 `range=month`；`selectRange()` 清空曲线再拉，旧响应按 `range/currency` 比对丢弃；组合名从 `PortfolioRepository.portfolios(currency)` 缓存里按 id 匹配。接口失败不读缓存，`points.size < 2` 视为无数据。

## 6. 状态管理约定

### 6.1 UiState 形状

每个页面一个 `data class XxxUiState`，字段显式表达「初始加载 / 刷新 / 有数据 / 有错误」：

```kotlin
data class HomeUiState(
    val initialized: Boolean = false,          // false = 还在读本地配置/缓存，显示整页 loading
    val loading: Boolean = false,              // 首次或切换筛选的加载
    val refreshing: Boolean = false,           // 下拉刷新中
    val displayCurrency: String = "USD",
    val selectedPortfolioId: String? = null,   // null = 全部资产
    val portfolios: List<PortfolioBrief> = emptyList(),
    val overview: Overview? = null,            // 全部资产视图数据
    val summary: PortfolioSummary? = null,     // 单组合视图数据
    val fromCache: Boolean = false,            // 当前展示的是缓存（显示黄条）
    val cacheSavedAt: Long? = null,
    val errorMessage: String? = null,          // 非空时显示错误条/错误页
    val marketRefreshRunning: Boolean = false, // 下拉刷新请求进行中
)
```

- 一次性提示（Snackbar）走 `Channel<UiMessage>(Channel.BUFFERED)`，`UiMessage(text)`；不要在 State 里放 `snackbarText` 再手动清空。
- 切换筛选（点组合胶囊）：`selectedPortfolioId` 变了 → `loading = true` → 并行「上次缓存的该视图」秒显 → 拉网络 → `loading = false`。
- 全局 `AppSettings`（服务器已配置?、Token 是否存在、币种、配色）由 `SettingsRepository.settings: StateFlow<AppSettings>` 暴露，需要它的页面 `collectAsStateWithLifecycle`。

### 6.2 错误模型

```kotlin
sealed interface AppError {
    data object Unauthorized : AppError                       // 401
    data class NotFound(val message: String) : AppError       // 404 + detail
    data class Validation(val message: String) : AppError     // 422，取 detail 拼接
    data class Server(val message: String) : AppError         // 5xx / 其他 detail
    data object Network : AppError                            // IOException / Timeout / UnknownHost
    data class Unknown(val message: String?) : AppError
}
```

`ErrorMapper.from(throwable)`：`AppError` 原样返回；`HttpException` 按状态码解析 `{"detail": String | Array[{msg,loc}]}`；422 数组转成「字段: 原因」；`IOException` → `Network`。**UI 展示后端 `detail` 原文**（后端给的就是中文）。

### 6.3 轮询规则

- 轮询在 `HomeViewModel` / `HealthViewModel` 内，由 UI 的 `repeatOnLifecycle(STARTED)` 驱动：Composable 收集一个 `pollTrigger` flow（或调用 `viewModel.startPolling()` 返回的 flow），**切后台自动停、回前台先立即拉一次再继续**。
- 节奏：响应里 `marketStatus.any { it.isOpen } == true` → 每 **30 秒** `GET` 当前视图（overview 或 summary，带 currency）；全部休市 → **停止自动轮询**（回前台/下拉才拉）。
- 轮询只调读接口，**不调 `POST .../refresh` 与 `POST /market/refresh`**（那会强制打外部行情源）。服务端自己每 60s 刷新行情，客户端 30s 读的是服务端缓存（TTL 75s），不会加重外部源负担。
- 轮询失败静默（保留旧数据，不弹 Snackbar）；连续失败 3 次 → 显示黄条「同步中断」。下拉刷新失败才弹 Snackbar。

```kotlin
// ViewModel 内的轮询骨架
fun pollFlow(): Flow<Unit> = flow {
    while (currentCoroutineContext().isActive) {
        emit(Unit)
        delay(if (lastMarketOpen) 30_000 else break)   // break 直接结束 flow
    }
}
// Screen 内: LaunchedEffect(Unit) { lifecycleOwner.repeatOnLifecycle(STARTED) { vm.pollFlow().collect { } } }
```

（上面是语义示意；实现时把 `flow { }` 写成 `while (isActive) { delay(interval); load(silent = true) }` 并在 Composable 的 `LaunchedEffect(selectedPortfolioId)` 中用 `repeatOnLifecycle` 包裹即可。）

### 6.4 线程与副作用的通用规则

- 一切 IO `suspend`；ViewModel 里只有 `viewModelScope.launch`。
- TextField 输入状态放 Composable 的 `rememberSaveable`（纯 UI 状态）；需要参与业务校验的（搜索词）放 ViewModel（防抖在 ViewModel 里做：`MutableStateFlow<String>` + `debounce(300).distinctUntilChanged().flatMapLatest { search(it) }`）。
- 金额的 `BigDecimal` 解析失败在 Debug 构建 `error()`，Release 构建回退 `BigDecimal.ZERO`（来自后端的数据理论上不会失败，失败说明契约变了要立刻发现）。

## 7. 数据层

### 7.1 `PortfolioApi.kt`（Retrofit，18 个接口全列）

```kotlin
interface PortfolioApi {
    // 0 健康检查（免鉴权）
    @GET("healthz") suspend fun healthz(): Map<String, String>

    // 1-2 组合
    @GET("api/v1/portfolios") suspend fun listPortfolios(@Query("currency") currency: String): PortfolioListOut
    @POST("api/v1/portfolios") suspend fun createPortfolio(@Body body: PortfolioCreate): PortfolioOut
    // 3 overview
    @GET("api/v1/portfolios/overview") suspend fun overview(@Query("currency") currency: String): OverviewOut
    // 4-5 改/删组合
    @PATCH("api/v1/portfolios/{id}") suspend fun updatePortfolio(@Path("id") id: String, @Body body: PortfolioUpdate): PortfolioOut
    @DELETE("api/v1/portfolios/{id}") suspend fun deletePortfolio(@Path("id") id: String)
    // 6-7 单组合汇总 / 强制刷新
    @GET("api/v1/portfolios/{id}/summary") suspend fun summary(@Path("id") id: String, @Query("currency") currency: String?): PortfolioSummaryOut
    @POST("api/v1/portfolios/{id}/refresh") suspend fun refreshPortfolio(@Path("id") id: String, @Query("currency") currency: String?): PortfolioSummaryOut
    // 8-9 快照
    @GET("api/v1/portfolios/{id}/snapshots") suspend fun snapshots(@Path("id") id: String, @Query("days") days: Int, @Query("currency") currency: String?): SnapshotListOut
    @POST("api/v1/portfolios/{id}/snapshots") suspend fun createSnapshot(@Path("id") id: String): SnapshotPointOut
    // 10-12 持仓
    @POST("api/v1/portfolios/{id}/holdings") suspend fun addHolding(@Path("id") portfolioId: String, @Body body: HoldingCreate): HoldingMutationOut
    @PUT("api/v1/portfolios/{id}/holdings/{hid}") suspend fun updateHolding(@Path("id") portfolioId: String, @Path("hid") holdingId: String, @Body body: HoldingUpdate): HoldingMutationOut
    @DELETE("api/v1/portfolios/{id}/holdings/{hid}") suspend fun deleteHolding(@Path("id") portfolioId: String, @Path("hid") holdingId: String)
    // 13-15 标的
    @GET("api/v1/assets/search") suspend fun searchAssets(@Query("q") q: String, @Query("limit") limit: Int = 20, @Query("with_quote") withQuote: Boolean = true): AssetSearchOut
    @GET("api/v1/assets/{symbolKey}") suspend fun assetDetail(@Path("symbolKey") symbolKey: String): AssetDetailOut
    @PATCH("api/v1/assets/{symbolKey}") suspend fun patchAssetSector(@Path("symbolKey") symbolKey: String, @Body body: AssetSectorUpdate): AssetDetailOut
    // 16-17 市场
    @GET("api/v1/market/status") suspend fun marketStatus(): MarketStatusOut
    @POST("api/v1/market/refresh") suspend fun refreshMarket(@Body body: MarketRefreshRequest = MarketRefreshRequest()): MarketRefreshOut
}
```

要点：
- Retrofit 的 `baseUrl` 固定为占位 `http://localhost/`，真实地址由 `DynamicBaseUrlInterceptor` 重写 scheme/host/port；Path 里**不要**带 `/api/v1` 前缀重复（上面的路径相对 `localhost/` 就是完整路径）。
- `symbolKey` 含冒号（`US:NVDA`）——Retrofit 会自动编码 `:` 为 `%3A`，FastAPI 能正确解码，无需手动处理；`@Path` 不加 `encoded = true`。
- 返回类型不使用 `Response<T>`，让非 2xx 直接抛 `HttpException`，由 `ErrorMapper` 统一翻译。
- `DELETE` 返回 204 无体 → 返回类型写 `Unit`（Retrofit 对 204 + Unit 正常）。
- `RefreshMarket` 的 body 可以是 `{}`：`MarketRefreshRequest(portfolioId = null)` 序列化时 `encodeDefaults=false` 会变 `{}`，服务端接受。

### 7.2 DTO 与 Domain

- `Dtos.kt`：`@Serializable data class`，类名与 `openapi.json` 的 schema 同名（`OverviewOut`、`PortfolioSummaryOut`、`PortfolioBriefOut`、`HealthOut`、`WarningOut`、`AllocationOut`、`AllocationItemOut`、`TodayPnlOut`、`MarketStatusOut`、`MarketStatusItemOut`、`FxOut`、`SnapshotListOut`、`SnapshotPointOut`、`AssetSearchOut`、`AssetSearchItemOut`、`AssetDetailOut`、`MarketRefreshOut`、`HoldingOut`、`HoldingMutationOut`、`HoldingBasicOut`、`PortfolioOut`、`PortfolioCreate`、`PortfolioUpdate`、`HoldingCreate`、`HoldingUpdate`、`MarketRefreshRequest`、`AssetSectorUpdate`）。
- **所有数字字段在 DTO 里声明为 `String`**（OpenAPI 里就是 string；null 可空的标 `String?`）。
- `Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }`。
- `DtoMappers.kt`：`String → BigDecimal`（`toBigDecimalOrNull()`）、`String? → BigDecimal?`；`Instant.parse(iso)` 解析 `generated_at/price_ts/created_at`（兼容 `Z` 与 `+00:00`，用 `OffsetDateTime.parse(...).toInstant()` 更稳）；`is_open` 保持 Boolean。领域模型里所有金额/数量/权重/百分比/汇率都是 `BigDecimal`，时间 `java.time.Instant`，币种/市场用 `String`（**不做 enum 强转**，后端未来加币种/行业时客户端不会崩）。

领域模型（`domain/model/Models.kt` 摘要）：

```kotlin
data class Fx(val usdCny: BigDecimal, val date: String, val source: String)
data class MarketStatus(val market: String, val label: String, val isOpen: Boolean)
data class TodayPnl(val market: String, val label: String, val currency: String, val amount: BigDecimal, val amountDisplay: BigDecimal, val pct: BigDecimal)
data class HoldingBasic(val id: String, val symbolKey: String, val symbol: String, val market: String,
                        val assetType: String, val name: String, val currency: String, val sector: String?,
                        val quantity: BigDecimal, val avgCost: BigDecimal, val lastPrice: BigDecimal,
                        val prevClose: BigDecimal?, val priceTs: Instant?, val priceSource: String?, val stale: Boolean,
                        val marketValue: BigDecimal, val marketValueDisplay: BigDecimal, val weight: BigDecimal,
                        val pnl: BigDecimal, val pnlDisplay: BigDecimal, val pnlPct: BigDecimal,
                        val todayPnl: BigDecimal?, val todayPnlPct: BigDecimal?)
data class Warning(val code: String, val level: String, val title: String, val message: String, val symbols: List<String>, val deducted: Int)
data class Health(val score: Int?, val grade: String?, val gradeLabel: String?, val warnings: List<Warning>)
data class AllocationSlice(val key: String, val label: String, val weight: BigDecimal, val value: BigDecimal, val isOpen: Boolean? = null)
data class Allocation(val byAssetType: List<AllocationSlice>, val byMarket: List<AllocationSlice>, val byCurrency: List<AllocationSlice>, val bySector: List<AllocationSlice>)
data class PortfolioBrief(val id: String, val name: String, val baseCurrency: String, val holdingsCount: Int,
                          val totalValue: BigDecimal, val totalCost: BigDecimal, val totalPnl: BigDecimal, val totalPnlPct: BigDecimal,
                          val todayPnl: List<TodayPnl>, val healthScore: Int?, val healthGrade: String?)
data class Overview(val displayCurrency: String, val fx: Fx, val marketStatus: List<MarketStatus>, val totalValue: BigDecimal,
                    val totalCost: BigDecimal, val totalPnl: BigDecimal, val totalPnlPct: BigDecimal, val todayPnl: List<TodayPnl>,
                    val health: Health, val allocation: Allocation, val holdings: List<HoldingBasic>, val portfolios: List<PortfolioBrief>, val generatedAt: Instant)
data class PortfolioSummary(val portfolioId: String, val name: String, val baseCurrency: String, val displayCurrency: String, val fx: Fx,
                            val marketStatus: List<MarketStatus>, val totalValue: BigDecimal, val totalCost: BigDecimal,
                            val totalPnl: BigDecimal, val totalPnlPct: BigDecimal, val todayPnl: List<TodayPnl>, val health: Health,
                            val allocation: Allocation, val holdings: List<HoldingBasic>, val generatedAt: Instant)
data class SnapshotPoint(val date: String, val totalValue: BigDecimal, val totalCost: BigDecimal, val pnl: BigDecimal, val pnlPct: BigDecimal)
data class AssetOption(val symbolKey: String, val symbol: String, val market: String, val assetType: String, val name: String,
                       val pinyin: String?, val currency: String, val lastPrice: BigDecimal?, val prevClose: BigDecimal?, val pctChg: BigDecimal?)
data class AssetDetail(val symbolKey: String, val symbol: String, val market: String, val assetType: String, val name: String,
                       val pinyin: String?, val currency: String, val sector: String?, val sectorSource: String?,
                       val lastPrice: BigDecimal?, val prevClose: BigDecimal?, val pctChg: BigDecimal?, val priceTs: Instant?, val priceSource: String?, val stale: Boolean)
```

（实现时以 `docs/openapi.json` 的 required 为准；`sample-overview.json` 是现成的 JSON fixture，直接拿来做映射单测。）

### 7.3 Repository 约定

```kotlin
data class Cached<T>(val data: T, val fromCache: Boolean, val savedAt: Long)   // savedAt = 毫秒时间戳

interface PortfolioRepository {
    suspend fun overview(currency: String): Cached<Overview>                  // 网络失败→回退缓存；无缓存→抛 AppError
    suspend fun summary(portfolioId: String, currency: String): Cached<PortfolioSummary>
    suspend fun refreshOverview(currency: String): Overview                    // 下拉刷新「全部资产」：POST /market/refresh → GET overview
    suspend fun refreshSummary(portfolioId: String, currency: String): PortfolioSummary   // POST /portfolios/{id}/refresh
    suspend fun snapshots(portfolioId: String, days: Int, currency: String): List<SnapshotPoint>   // 不缓存（或仅内存）
    suspend fun createSnapshot(portfolioId: String): SnapshotPoint
    suspend fun createPortfolio(name: String, baseCurrency: String): PortfolioBrief?     // 返回创建结果；列表由下次 overview 刷新带出
    suspend fun updatePortfolio(id: String, name: String?, baseCurrency: String?): Unit
    suspend fun deletePortfolio(id: String): Unit
    suspend fun addHolding(portfolioId: String, symbolKey: String, quantity: BigDecimal, avgCost: BigDecimal): Boolean // 返回 merged
    suspend fun updateHolding(portfolioId: String, holdingId: String, quantity: BigDecimal?, avgCost: BigDecimal?): Unit
    suspend fun deleteHolding(portfolioId: String, holdingId: String): Unit
    suspend fun cachedSummary(portfolioId: String, currency: String): PortfolioSummary?   // 同步读缓存，给详情页/添加页秒显
    suspend fun invalidateAll()                                                // 清缓存（切服务器时）
}
```

- **缓存键**：`overview:{currency}`、`summary:{portfolioId}:{currency}`。
- **写缓存**：任何成功的 overview/summary 响应（含 `refreshPortfolio` 的返回值）都覆盖对应 key。
- **回退顺序**（`overview`/`summary`）：先尝试网络（成功→写缓存→`fromCache=false`）→ 失败且缓存存在→返回缓存 `fromCache=true`（即使失败是 401 也不回退，401 直接抛）→ 无缓存→抛 `AppError`。
- 组合名列表（筛选条 chips）来自 `overview.portfolios`；单组合视图时 chips 用 `cachedSummary` 之外的方式拿：**Repository 额外缓存上一次 overview 的 `portfolios` 列表**（key `portfolios:{currency}`），保证首页切到单组合后筛选条不消失。下拉刷新单组合时只刷该组合。
- 删除/更新组合等写操作成功后，主动清掉受影响缓存（`summary:{id}:*`、`overview:*`），保证下次读新数据。

### 7.4 本地缓存（Room）

```kotlin
@Entity(tableName = "cached_payload")
data class CachedPayloadEntity(
    @PrimaryKey val cacheKey: String,   // "overview:USD" / "summary:<uuid>:USD" / "portfolios:USD"
    val payload: String,                // 后端原始响应 JSON 文本
    val savedAt: Long,                  // System.currentTimeMillis()
)

@Dao interface CacheDao {
    @Query("SELECT * FROM cached_payload WHERE cacheKey = :key") suspend fun get(key: String): CachedPayloadEntity?
    @Upsert suspend fun put(entity: CachedPayloadEntity)
    @Query("DELETE FROM cached_payload") suspend fun clear()
    @Query("DELETE FROM cached_payload WHERE cacheKey LIKE :prefix || '%'") suspend fun deleteByPrefix(prefix: String)
}
```

- 存原始 JSON（DTO 序列化字符串），读出再用同一个 `Json` 反序列化为 DTO → 避免维护第二套表结构，新增字段零成本。
- 缓存时不做 TTL：回退缓存只在网络失败时用；页面每次 `STARTED` 都会拉网络刷新，所以不需要过期判断。UI 上只要有 `fromCache` 就显示「缓存时间 HH:mm」。
- `CacheDatabase`：`version = 1`，`exportSchema = false`。

### 7.5 配置存储

```kotlin
data class AppSettings(val baseUrl: String, val hasToken: Boolean, val currency: String, val redUpGreenDown: Boolean, val selectedPortfolioId: String?)
```

- `SettingsStore`（DataStore Preferences）：`base_url`、`display_currency`（默认 `USD`，与设计稿一致）、`red_up_green_down`（默认 `true`）、`selected_portfolio_id`。
- `TokenStore`（EncryptedSharedPreferences，文件名 `pfapp_secure`，`MasterKey.ENCRYPTION_AEAD`/`KEY_SCHEME_AES_GCM`）：`api_token`。接口：`String? get()`、`void set(String)`、`void clear()`。
- `SettingsRepository` 合并两者暴露 `settings: StateFlow<AppSettings>`（`stateIn(scope, Eagerly, initial)`，组合两个 flow）。

### 7.6 OkHttp 拦截器

```kotlin
class DynamicBaseUrlInterceptor(@Volatile var baseUrl: HttpUrl) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val req = chain.request()
        val url = req.url.newBuilder()
            .scheme(baseUrl.scheme).host(baseUrl.host).port(baseUrl.port)
            .build()
        return chain.proceed(req.newBuilder().url(url).build())
    }
}

class AuthInterceptor(private val tokenProvider: () -> String?) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val req = chain.request()
        val token = tokenProvider()
        if (token.isNullOrBlank() || req.url.encodedPath == "/healthz") return chain.proceed(req)
        return chain.proceed(req.newBuilder().header("Authorization", "Bearer $token").build())
    }
}
```

- 两者持有「当前值」的提供者：Hilt 里用一个 `@Singleton class RuntimeConfig`（`@Volatile var baseUrl: HttpUrl`、`@Volatile var token: String?`）作为唯一可变源；`SettingsRepository` 在 settings flow 变化时写它。OkHttp 拦截器不放协程，不 `runBlocking`。
- OkHttpClient：`connectTimeout 10s / readTimeout 15s / writeTimeout 15s`；`retryOnConnectionFailure(true)`；Debug 构建加 `HttpLoggingInterceptor(BODY)`（但**打印前把 Authorization 头替换为 `Bearer ***`**）。
- 401 处理：`AuthEventBus` 由 Repository 在捕获 `AppError.Unauthorized` 时调用 `authEventBus.notify()`（而不是在拦截器里判断，免得 `healthz` 之类的边界绕不清）。

### 7.7 Hilt 绑定速查

```kotlin
@Module @InstallIn(SingletonComponent::class) object NetworkModule {
    @Provides @Singleton fun json(): Json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }
    @Provides @Singleton fun okHttp(runtime: RuntimeConfig, authEventBus: AuthEventBus): OkHttpClient = ...
    @Provides @Singleton fun retrofit(client: OkHttpClient, json: Json): Retrofit = Retrofit.Builder()
        .baseUrl("http://localhost/")
        .client(client)
        .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
        .build()
    @Provides @Singleton fun api(retrofit: Retrofit): PortfolioApi = retrofit.create(PortfolioApi::class.java)
}
```
`RepositoryModule` 用 `@Binds` 把 `PortfolioRepositoryImpl` 绑到 `PortfolioRepository` 等三个接口。`RuntimeConfig`、`AuthEventBus`、`CacheDatabase`、`SettingsStore`、`TokenStore` 均 `@Singleton`。

## 8. 金额、精度与展示规则（最重要的一节）

后端契约铁律：**所有数字都是字符串，客户端不得用 Double 参与计算**。客户端只做「解析 → 展示/着色」，**不重算**任何合计、权重、涨跌幅（一切以服务端返回为准）。

| 内容 | 规则 | 示例 |
| :--- | :--- | :--- |
| 解析 | `str.toBigDecimalOrNull()`；失败 Debug 抛错，Release 用 `BigDecimal.ZERO` | `"1516.4400"` → `1516.4400` |
| 大额金额（总资产、累计收益） | 千分位 + 2 位小数，`RoundingMode.HALF_UP`；不显示币种符号时币种写在标签里 | `67,161.71`，标签 `总资产净值 (USD)` |
| 带符号金额（今日盈亏） | `+`/`-` 前缀 + 符号 + 千分位 2 位；CNY 用 `¥`，USD 用 `$`；正数必须显式 `+` | `+¥3,032.80`、`+$924.98`、`-¥3.45` |
| 价格（持仓卡/详情/搜索结果） | 币种符号 + 2 位小数（接口给 4 位，展示截到 2 位） | `$128.40`、`¥1,520.00` |
| 百分比 | 2 位小数 + `%`；带符号规则同上（`+42.10%`、`-3.45%`） | `+16.40%`（展示时可去尾零成 `+16.4%`，**全 App 统一：百分比固定 2 位**，设计稿 16.4% 是省了尾零，选固定 2 位更规整） |
| 股数 | `stripTrailingZeros().toPlainString()` + ` 股` | `150.0000` → `150 股` |
| 权重（占比） | 2 位小数 + `%`，不带符号 | `占比 28.5%`（即 `weight` 原样 2 位即可：`28.48` → `28.48%`，设计稿里 28.5% 是一位，**以接口 2 位为准**） |
| 汇率 | 原样 4 位 | `汇率 6.7038` |
| 着色 | `> 0` 涨色、`< 0` 跌色、`= 0` 中性灰；默认红涨绿跌：涨 `#E21E47`、跌 `#189669`；设置切「绿涨红跌」时对调。**注意：A 股惯例/设计稿是红涨绿跌** | |
| 负号 | 用 ASCII `-`，不要用全角 `－`；`-0.00` 归一成 `0.00` | |

**今日盈亏块规则（写死在组件 `TodayPnlLines` 里，全 App 唯一实现）**：
- 输入 `List<TodayPnl>` + `displayCurrency`；**逐项渲染，不求和、不合并**。
- 每行：`「{label} {signedSymbolAmount}（{signedPct}）」`，例：`A股 +¥3,032.80（+1.66%）`。
- 当 `displayCurrency != item.currency` 时追加第二行小字：`≈ {amount_display 按展示币种格式化}`，例 `≈ +$448.10`。`amount_display` 只用于这一行。
- 列表为空（理论不会，空组合时 `today_pnl=[]`）→ 不渲染该区块。

**`MoneyFormatter` 纯函数清单**（`core/format/MoneyFormatter.kt`，全部可单测）：
`formatAmount(v: BigDecimal): String`（千分位 2 位，无符号）、`formatWithSymbol(v: BigDecimal, currency: String, signed: Boolean): String`、`formatPct(v: BigDecimal, signed: Boolean): String`、`formatQuantity(v: BigDecimal): String`、`formatFx(v: BigDecimal): String`、`currencySymbol(currency: String): String`（USD `$`、CNY `¥`、其它原样代码）、`signOf(v: BigDecimal): Int`。用 `NumberFormat` 或 `DecimalFormat("#,##0.00")` 但**symbols 用 Locale.US**（避免逗号/小数点随系统语言变化）；人民币也按 `¥1,234.56` 展示（不展示「￥」全角）。

## 9. 视觉规范（从设计稿取色）

> 取色为像素采样近似值，最终以设计交付为准；全部集中定义在 `core/ui/theme/Color.kt`，禁止在页面里写死色值。
>
> **深色模式（v1.13.0）**：`Color.kt` 定义 `LightAppColors` / `DarkAppColors` 两套 `AppColors`（浅色值同上表；深色 pageBg `#0E1117`、surface `#171B24`、textPrimary `#E8ECF4`、chipDark 改为品牌蓝 `#3D7BFF` 等），通过 `LocalAppColors` 下发，并用同名 `@Composable getter`（`PageBg`/`SurfaceWhite`/`TextPrimary` …）保持原有调用点不变；`PortfolioTheme(darkTheme = isSystemInDarkTheme())` 同时切换 `LocalPnlColors` 与 Material3 `darkColorScheme`。Canvas/WebView 等非 composable 处需在进入前 hoist 成局部变量；文章页 WebView 用 `isAlgorithmicDarkeningAllowed`(API 33+)/`forceDark`(API 29–32) 让网页变深。

| Token | 值 | 用途 |
| :--- | :--- | :--- |
| `PageBg` | `#F5F7FB` | 页面背景（非纯白） |
| `SurfaceWhite` | `#FFFFFF` | 顶栏、持仓卡 |
| `HeroStart` / `HeroEnd` | `#12182D` → `#1B2639` | 总资产卡对角渐变 |
| `TextPrimary` | `#0C1323` | 标题、代码、金额 |
| `TextSecondary` | `#6B7280` | 名称、股数、说明 |
| `TextTertiary` | `#9CA3AF` | 占位、无数据 |
| `UpRed` | `#E21E47` | 涨（红涨绿跌模式） |
| `DownGreen` | `#189669` | 跌（红涨绿跌模式） |
| `AccentGreen` | `#6DE7B5` | 「盘中同步中」圆点（深色卡上） |
| `ChipDark` | `#0C1321` | 选中胶囊底 |
| `ChipLight` | `#C0C7D2`（近似；实际用 `#EEF1F6` 浅灰底）配深灰字 | 未选中胶囊底 |
| `BadgeUsBg` / `BadgeUsText` | `#ECF6FF` / `#2A66DD` | US 徽标 |
| `BadgeCnBg` / `BadgeCnText` | `#FFFBEA` / `#D87912` | CN 徽标 |
| `BadgeEtfBg` / `BadgeEtfText` | `#F4EBFF` / `#9239E0` | ETF 徽标 |
| `WarningRed` / `WarningYellow` | `#E21E47` / `#F5A524` | 预警条 |
| `BannerCache` | `#FFF7E6` 底 + `#B45309` 字 | 缓存提示条 |
| `ErrorRed` | `#D92D20` | 错误态 |

- 圆角：卡片 20–24dp，胶囊 = 高度一半，弹层顶部 24dp。页面左右边距 16dp，卡片间距 12dp，卡片内边距 16dp。
- 字体：系统无衬线即可（中文用系统默认 PingFang/HarmonyOS Sans 回退）；数字统一 `fontFeatureSettings = "tnum"`；字号：总资产 34sp Bold、页面标题 26sp Bold、卡片标题 14sp Medium、持仓代码 17sp Bold、持仓名称 14sp、列表右侧价格 17sp Bold、涨跌幅 15sp Medium、徽标 11sp Bold、Tab 标签 11sp。
- 组件规格：
  - `MarketBadge(assetType, market)`：ETF → `ETF` 紫；否则 `US` 蓝 / `CN` 橙；高 ≈ 22dp，圆角 6dp。
  - `PnLText(value, mode)`：按 `signOf` 与配色偏好取色，`tabular`。
  - `DonutChart(slices)`：Canvas 画环（粗 22dp，中心留空显示总市值 2 行：`总市值` + 金额）；扇区颜色固定表：蓝 `#2A66DD`、橙 `#F59E0B`、紫 `#9239E0`、绿 `#189669`、青 `#0891B2`、粉 `#EC4899`、灰 `#9CA3AF`（循环，最多 8 色，超出归「其他」灰）；按 `value.toDouble()` 求比例——**此处允许 Double 仅用于画弧角度**（不参与金额展示）。
  - `LineChart(points, valueOf, color)`：Canvas 画折线 + 渐变填充 + 端点；Y 轴 3 条网格线（最小值/中间/最大值，标签用金额格式）；X 轴首尾日期。单点画圆点。
  - 加载态：整页用 `CircularProgressIndicator` 居中；列表刷新用顶部细进度条 / `PullToRefreshBox` 自带指示器；按钮内 loading 用 16dp 转圈替换文字。
- 动效：默认即可（不用自定义动画，减少复杂度）。

## 10. 关键场景时序

1. **冷启动**：`MainActivity` → `settings` flow 首个值 → 若 `baseUrl` 空或 `!hasToken` → 进设置页（引导态）；否则 → `HomeViewModel.init` 读 `selectedPortfolioId` + `currency` → 先读 Room 缓存（有则立即渲染 + 黄条「缓存数据」）→ 并发网络 `GET overview`（有选定单组合时再 `GET summary`）→ 成功覆盖 UI 并写缓存 → `initialized=true`。
2. **切组合胶囊**：`onSelectPortfolio(id?)` → 写 `SettingsStore.selectedPortfolioId` → `loading=true` → 先展示该视图缓存（若有）→ 网络返回 → 更新。`id == null` 只请求 `overview`；非空请求 `summary(id, currency)` 并顺带 `overview` 刷新 chips（仅当 chips 缓存缺失或超过 5 分钟，或下拉刷新时）。
3. **切展示币种**（设置页）：`currency` 变化 → 首页/体检下一次显示时自动按新 `currency` 重拉（旧币种缓存仍保留在 Room，按 key 区分）。
4. **下拉刷新**：见 §5.2 第 8 条；期间 `refreshing=true`；完成后 Snackbar（若 `MarketRefreshOut.failed` 非空：`部分标的刷新失败：NVDA`）。
5. **添加持仓**：见 §5.4；成功后返回首页，`HomeViewModel` 刷新当前视图（若当前为「全部资产」调 `overview`，若为单组合调 `summary`；若在「全部资产」下添加后想保持当前筛选，就留在原筛选）。
6. **删除/改持仓/改行业**：操作成功 → 刷新对应 `summary`（清缓存再拉）→ 返回上一页时首页自动是最新的（因为缓存被覆盖）。
7. **体检页首次进入**：若首页已加载过 overview/summary（Repository 内存里保留最近一次成功结果 `@Singleton` 的 `lastOverview` / `lastSummary` Map），直接展示不再发请求；否则走与首页相同的 `overview`/`summary`。
8. **401**：任意请求抛 `AppError.Unauthorized` → Repository 调 `AuthEventBus.notify()` → `MainActivity` 的 `LaunchedEffect` 收集 → `navController.navigate("settings")` + Snackbar。

## 11. 测试策略与结果（as-built）

纯 JVM 单测，不需要模拟器。`./gradlew :app:testDebugUnitTest` → **26 个用例全部通过**（3 个测试类）。未引入 MockWebServer/Turbine/ViewModel 单测（原计划的 `PortfolioApiTest` / `HomeViewModelTest` / `HealthViewModelTest` 顺延到 V1.1）。

| 测试文件 | 用例数 | 内容 |
| :--- | :---: | :--- |
| `MoneyFormatterTest` | 10 | `formatAmount`（千分位、2 位 HALF_UP、-0.001→`0.00` 归一）；`formatWithSymbol`（`$`/`¥`/未知币种、正负号、0）；`formatPct`（带符号）；`formatQuantity`（去尾零）；`formatFx`（4 位）；`parsePositiveDecimal` 合法/非法边界（0、负数、`1e3`、`.5`、7 位小数、13 位整数、逗号）；`sanitizeDecimalInput`（只留数字与一个小数点、整数 ≤12 位、小数 ≤6 位） |
| `DtoMapperTest` | 6 | 解析 `src/test/resources/sample_overview.json`（**合成的 4 持仓样例**：QQQ / NVDA / 600519 / 511010）→ `OverviewOutDto.toDomain()`；断言 `totalValue=74384.20`、`totalCost=59829.52`、`totalPnl=14554.68`、`totalPnlPct=24.33`、`fx.usdCny=7.24`、`marketOpen=true`；`todayPnl` 两条且分开（CN `CNY 3004.00 / display 448.10 / 2.02%`，US `USD 922.28 / 922.28 / 1.81%`）；`health.score=70 / grade=B / 良好 / 3 条 warnings 扣分 [12,10,8]`；`byAssetType` ETF `41.11/30580.60`、STOCK `58.89/43803.60`；`byMarket` US `69.59/51763.60`、CN `30.41/22620.60`；`bySector` 4 组（宽基指数 `34.63` 等）；持仓 QQQ `weight=34.63 / pnlPct=35.58 / marketValueDisplay=25760.00`，600519 `marketValue=163773.00 / display=22620.60 / weight=30.41`；`portfolios[]` 简要 1 条 |
| `ErrorMapperTest` | 10 | 用 `okhttp3.Response.error(code, body)` 构造 `HttpException`：401→`Unauthorized`（文案含 Token）；404 带 `{"detail":"组合不存在"}`→`NotFound`，无 body→`NotFound("资源不存在")`；422 FastAPI 数组 detail→`Validation("quantity: 输入应大于 0；avg_cost: 字段必填")`，`loc=["body"]` 时剥掉 body 前缀；500 空 body→`Server("服务器错误（500）")`；502 带 detail→`Server(detail)`；`IOException`→`Network`；其他异常→`Unknown(msg)`；`parseDetail` 空串/非 JSON/无 detail 键/正常 detail 四种输入 |

> 说明：仓库里的 `docs/sample-overview.json` 是后端真实跑出的 3 组合 7 持仓样例（total `81879.30`），与单测 fixture（4 持仓、total `74384.20`）**不是同一份**，不要混用数值。

## 12. 构建、验证与环境记录（as-built）

**已在用户本机 Windows 上真实构建通过**（2026-12-21），不再是「只能写不能编」：

| 项 | 实际值 |
| :--- | :--- |
| 构建机 | 用户本机 Windows（PowerShell 7），工程目录 `D:\Project\Test1\android`（由用户用 Android Studio 新建的模板工程 `C:\Users\xhly9\AndroidStudioProjects\MyComposeApp` 拷贝而来；原模板工程已按要求删除；2026-12-21 工程整体迁至 D 盘 `D:\Project\Test1`，C 盘旧工程副本已删除） |
| JDK | Android Studio 自带 JBR（OpenJDK 21.0.10），`JAVA_HOME='D:\Software\Android Studio\jbr'`；**注意 PATH 上的默认 java 是 JDK 1.8，不能用于 Gradle** |
| Android SDK | `C:\Users\xhly9\AppData\Local\Android\Sdk`；本轮新装 `cmdline-tools;latest`（commandlinetools-win-11076708）、`platforms;android-35`、`build-tools;35.0.0`（`androidx.core:core-ktx:1.15.0` 要求 compileSdk 35） |
| Gradle | 8.9（`gradle-wrapper.properties` 已生成，`validateDistributionUrl=false`，因 wrapper 生成时校验发行版 URL 失败用了 `--no-validate-url`）；本机 `~/.gradle` 已有 8.9 发行版与大部分依赖缓存 |
| 复现命令（Windows PowerShell） | `$env:JAVA_HOME='D:\Software\Android Studio\jbr'; cd <工程根>; .\gradlew.bat :app:testDebugUnitTest :app:assembleDebug --console=plain` |
| 结果 | `BUILD SUCCESSFUL`；单测 **26/26 passed**（0 failed / 0 skipped）；产物 `app/build/outputs/apk/debug/app-debug.apk`（12,860,900 字节），仓库另存一份 `dist/app-debug.apk` |
| 机器专属文件 | `android/local.properties`（`sdk.dir=...`）只在构建机存在，不入库；换机器在 Android Studio 打开工程会自动生成 |

**给别人/别的机器怎么跑**：
1. 用 Android Studio（Ladybug 2024.2+，自带 JDK 17+）直接 `Open` 仓库里的 `android/` 目录，等 Sync 完成后 Run；或
2. 命令行：装 JDK 17+、Android SDK（`platforms;android-35` + `build-tools;35.0.0`），在 `android/` 下建一个 `local.properties` 写 `sdk.dir=<你的 SDK 路径>`，然后 `./gradlew :app:assembleDebug`（Linux/macOS）或 `gradlew.bat :app:assembleDebug`（Windows）。
3. 真机安装：`adb install -r dist/app-debug.apk`（或把 APK 传到手机直接安装，需允许「安装未知来源应用」）。
4. 装好直接打开即可（地址与凭证已内置）→ 底部「设置」→「测试连接」显示「连接正常」→ 回首页。要连本机后端就在 `android/local.properties` 写 `pf.apiBaseUrl=http://10.0.2.2:8000`（模拟器）或局域网 IP 后重新打包。

**实现时踩到的编译问题（后来者注意）**：
- `Text(...)`  composable **没有** `fontFeatureSettings` 参数（那是 `TextStyle` 的属性），传了会报 "None of the following candidates is applicable"；已全部移除，等宽数字样式如需恢复请用 `style = TextStyle(fontFeatureSettings = "tnum")`。
- `AppError` 必须是 `Throwable` 子类（`sealed class AppError(message: String?) : Exception(message)`）才能被 `throw` 和 `catch (e: AppError)`；写成 `sealed interface` 编译不过。
- Kotlin 委托属性（`val state by ...`）在 `when` 分支里做 smart cast 会报错，先把 `state.xxx` 取到局部 `val` 再用。
- Retrofit 接口里的 DTO 名称要和 `Dtos.kt` 完全一致（`OverviewOutDto` / `AssetDetailOutDto` / `AssetSearchOutDto` / `HoldingMutationOutDto` / `MarketStatusOutDto` / `PortfolioOutDto` / `PortfolioListOutDto` / `PortfolioSummaryOutDto` / `SnapshotListOutDto` / `SnapshotPointOutDto`），没有 `XxxDto` 简写别名。
- `parsePositiveDecimal` 正则 `^\d{1,12}(\.\d{1,6})?$`：整数最多 12 位，所以 `1000000000000`（13 位）不合法，上限是 `999999999999.999999`。

### 12.1 真机联调：不依赖电脑局域网的测试方式

App 的「服务器地址」就是一个普通 URL（`normalizeBaseUrl` 支持 `http://` 和 `https://`，Manifest 已放行明文 + 系统信任 HTTPS 证书），所以**只要后端有一个手机能访问到的地址**即可，不要求手机和电脑在同一 Wi-Fi：

| 方式 | 做法 | 适用 / 注意 |
| :--- | :--- | :--- |
| **A. 公网隧道（推荐，零局域网、零电脑依赖）** | 在后端所在 Linux 机器（云主机 / 任意有公网的 Linux、macOS、WSL）上：后端 `uvicorn app.main:app --host 127.0.0.1 --port 8000` 跑起来后执行 `backend/scripts/public_tunnel.sh start`，脚本用 SSH 反向隧道（`ssh -R 80:localhost:8000 nokey@localhost.run`）拿回一个 `https://<随机>.app.lhr.life` 公网地址并打印出来。手机设置页填这个地址 + API Token。 | 手机 4G/5G 或任意 Wi-Fi 都能测；免费隧道无 SLA、域名可能轮换/断线，断了重新 `start` 拿新地址填进设置页即可。也可换 `cloudflared tunnel --url http://127.0.0.1:8000 --no-autoupdate`（部分网络下 Cloudflare 快速隧道会返回 502，此时用脚本的 SSH 隧道）。**注意 Token 等同于访问口令，别把地址+Token 发给别人；测完可停止隧道。** |
| **B. USB 线 + adb reverse（不用 Wi-Fi，但需要插着电脑）** | 手机开「开发者选项 → USB 调试」，USB 连电脑；电脑上后端跑在 8000 端口，然后 `adb reverse tcp:8000 tcp:8000`；App 设置页服务器地址填 `http://127.0.0.1:8000`。 | 完全不经过局域网/路由器；但依赖电脑和 USB 线，且后端必须在电脑上运行。`adb` 在 `%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe`。 |
| **C. 正式方案：后端部署到公网服务器** | 用 `backend/docker-compose.yml`（FastAPI + PostgreSQL + Redis）部署到有公网 IP/域名的 VPS，前置 Nginx + HTTPS 证书，设置强随机 `API_TOKEN` 与关闭 `/docs`。App 设置页填 `https://你的域名` + Token。 | 长期使用、不依赖任何开发机；需要一台云服务器和域名（可选）。 |

操作步骤（以方式 A 为例）：
1. 服务端确认：`curl https://<公网地址>/healthz` 返回 `{"status":"ok"}`；`curl -H "Authorization: Bearer <token>" https://<公网地址>/api/v1/market/status` 返回汇率与市场状态。
2. 手机安装 `dist/app-debug.apk`（v1.28.0 起地址与凭证内置，装好即用）。要用隧道地址调试：在 `android/local.properties` 写 `pf.apiBaseUrl=https://<公网地址>/` 重新打包 → 底部「设置」点「测试连接」→ 显示「连接正常」即可；若提示「内置凭证与服务器不一致」说明 Token 与该后端不匹配。
3. 空库首次打开是空态：先到「组合」点「＋」新建组合（基准币种 CNY 或 USD 都行），再在首页点「+ 添加持仓」搜索标的录入（A 股：代码/中文名/拼音首字母，如 `600519`、`茅台`、`gzmt`；美股：`NVDA`、`QQQ`）。

## 13. 里程碑与工作量

| 阶段 | 内容 | 产出文件 |
| :--- | :--- | :--- |
| M1 骨架 + 网络 + 设置 + 首页只读 | Gradle 配置、主题、导航、`core/network`、`data` 全部、设置页（含测试连接）、首页（全部资产 + 单组合、下拉刷新、缓存回退、轮询） | ~22 个 kt + 3 个构建文件 |
| M2 体检 Tab + 快照曲线 | `ScoreRing`、`WarningCard`、`DonutChart`、`SnapshotChartCard`、`LineChart` | ~7 个 kt |
| M3 持仓与组合 CRUD | 添加持仓页（防抖搜索）、持仓详情（改/删/改行业）、组合管理（新建/改名/删除） | ~6 个 kt |
| M4 打磨与测试 | 空态/错误态/引导态补齐、Snackbar 文案、单测 6 个文件、Accessibility contentDescription | 测试文件 |

## 14. 给实现 AI 的 10 条不变量（Android 版）

1. 金额/数量/权重/百分比/汇率：DTO 是 `String`，领域是 `BigDecimal`，**任何地方都不许 `toDouble()` 参与展示或计算**（唯一例外：Canvas 画弧/画线的坐标归一化）。
2. 今日盈亏：`TodayPnlLines` 逐市场渲染，**不加总、不平均、不改币种**；折算值只出现在 `amount_display` 的 `≈` 小字里。
3. 后端返回什么就展示什么：客户端**不重算** total、权重、pnl、健康分；只做格式化与着色。
4. 红 = 涨、绿 = 跌是**默认**（与设计稿一致），设置里可切「绿涨红跌」；颜色只能从 `theme/Color.kt` 取。
5. `POST /portfolios/{id}/holdings` 是**合并**语义、不幂等：提交按钮 loading 期间必须禁用，防抖 300ms 搜索也不能触发提交。
6. `refresh` 类接口（`POST .../refresh`、`POST /market/refresh`）只用于**用户主动下拉/按钮**；自动轮询只调 GET。
7. 写操作成功后必须让受影响缓存失效或覆盖；切换服务器地址必须清空全部缓存与内存态。
8. 筛选条「全部资产」走 `overview`（`holdings[].id` 为 null，只读）；单组合走 `summary`（可编辑）。不要把两者字段混用。
9. 401 → `AuthEventBus` → 设置页 + 一次 Snackbar；不要弹全局阻塞弹窗。
10. 改任何接口/字段前先看 `docs/openapi.json` 与 `docs/05-接口契约.md` §6 的契约变更规则；后端若加字段，客户端的 `ignoreUnknownKeys = true` 不会崩，但新字段要出现在 UI 必须同步更新 `Dtos.kt` 与 `DtoMappers.kt`。
11. （v1.36.16 新增，记账）**台账是唯一事实源，持仓是物化结果**：数量/成本/已实现只能由 `LedgerCalc.replay(期初 + 流水)` 推导后写回 `local_holdings` / `local_portfolios.realized_pnl`，任何页面不得单独改这三个数；手改持仓必须走 `LocalStore.foldSymbolIntoOpening`（流水归档 + 期初改写 + 已实现并入组合期初），否则下次结算会把用户的手改覆盖掉。

## 15. 与后端契约/原方案的差异备忘

- 原方案提到 Android 端 SSE（AI 报告流式）→ **V1 无 AI 报告，客户端没有任何 SSE/WebSocket**，全部是普通 REST + 客户端轮询。
- 后端 `GET /portfolios/overview` 同时返回 `portfolios[]` 简要汇总，所以筛选条 chips 不需要单独调 `GET /portfolios`（该接口保留，客户端仅在需要时可用）。
- 后端没有「恢复自动行业分类」接口，客户端的行业修正只做「设置成某个字符串」，没有重置按钮。
- 后端 `POST /portfolios/{id}/snapshots` 生成的是**今天**的快照且用当日已缓存/最新价，客户端「立即记录今日快照」按钮不传任何参数。
- `docs/04-数据模型.md` 的 6 张表是服务端表；客户端本地只有 `cached_payload` 一张表，不存业务主数据、不做离线写入队列。

## 16. 实现落地记录（as-built，2026-12-21）

本节记录最终代码与上文设计稿的**有意偏差 / 落地细节**，以代码为准。

### 16.1 依赖与构建配置（实际采用）

| 项 | 实际值 |
| :--- | :--- |
| 插件 | AGP 8.7.3、Kotlin 2.0.21、KSP 2.0.21-1.0.28、Hilt 2.52、kotlinx.serialization 插件 |
| Compose | BOM 2024.12.01（material3 1.3.1，`PullToRefreshBox` 需 `@OptIn(ExperimentalMaterial3Api::class)`）、activity-compose 1.9.3、navigation-compose 2.8.5、lifecycle 2.8.7（runtime-compose / viewmodel-compose / runtime-compose `collectAsStateWithLifecycle`）、material-icons（core 图标集，未用 extended） |
| 数据 | Retrofit 2.11.0 + `com.squareup.retrofit2:converter-kotlinx-serialization:2.11.0`（`asConverterFactory`）、OkHttp 4.12.0 + logging-interceptor、kotlinx-serialization-json 1.7.3、coroutines 1.9.0、datastore-preferences 1.1.1、Room 2.6.1（KSP）、security-crypto 1.1.0-alpha06、core-ktx 1.15.0 |
| 测试 | junit 4.13.2、kotlinx-coroutines-test 1.9.0 |
| SDK / 编译 | compileSdk 35 / targetSdk 35 / minSdk 26；`jvmTarget = 17`；`buildFeatures { compose = true; buildConfig = true }`；`testOptions.unitTests.isReturnDefaultValues = true`；`packaging.resources.excludes += META-INF/{AL2.0,LGPL2.1}` |
| Json | `Json { ignoreUnknownKeys = true; coerceInputValues = true }`（未用实验性 `explicitNulls`） |
| 应用标识 | applicationId / namespace `com.pfapp.portfolio`；app_name「我的组合」；versionName "1.0.0"（`BuildConfig.VERSION_NAME` 在设置页「关于」展示） |

### 16.2 与设计稿的结构差异

- **DI**：设计稿的 `di/AppModule|NetworkModule|DatabaseModule|RepositoryModule` 合并为 `core/di/DiModules.kt` 一个文件；`@IoDispatcher` 限定符定义在 `data/local/Cache.kt`。
- **事件总线**：`core/event/EventBus.kt` 一个文件放 `AuthEventBus`（暴露 `events: SharedFlow<Unit>` + `notifyUnauthorized()`，2 秒内去重）与 `DataChangeBus`（写操作/清缓存后通知首页与体检静默重载）。
- **错误模型**：`core/network/AppError.kt` 一个文件含 `AppError`（`sealed class ... : Exception`）、`userMessage()`、`ErrorMapper`（401→Unauthorized；404→NotFound；422→Validation，解析 FastAPI `detail` 数组并拼 `field: msg`；其余→Server；`IOException`→Network；其他→Unknown）。
- **网络**：`core/network/RuntimeConfig.kt` 一个文件含 `RuntimeConfig`、`DynamicBaseUrlInterceptor`、`AuthInterceptor`（`/healthz` 不带 Token）与 `normalizeBaseUrl(raw): String?`（用户可只填 `192.168.1.10:8000`，自动补 `http://` 与末尾 `/`）。Retrofit 的 baseUrl 固定占位 `http://localhost/`，真实地址运行时由拦截器重写 scheme/host/port。
- **Room 缓存**：`data/local/Cache.kt` 一个文件；单表 `cached_payload(cacheKey PK, payload, savedAt)`，`PayloadCache` 负责 JSON 序列化存取。缓存键：`overview:{currency}`、`summary:{portfolioId}:{currency}`、`portfolios:{currency}`。`PortfolioRepositoryImpl` 的 `overview()/summary()` 网络失败时回退缓存（`Cached(fromCache=true, savedAt=...)`），**401 不回退直接抛**；网络成功同时把 `overview.portfolios` 写入 `portfolios:{currency}`；写操作成功后 `deleteByPrefix` 失效相关键；`create/update/deletePortfolio` 失效 `summary:{id}:`、`overview:`、`portfolios:`。
- **UI 组件**：设计稿的分散组件合并到三个文件：`Components.kt`（MarketBadge / PnLText / StatusChip / FilterPill / SegmentedTabs / AppCard / PageHeader / SectionTitle / EmptyState / Banner / ErrorFull / ConfirmDialog / InfoRow / StaleTag / formatClock）、`Charts.kt`（DonutChart / AllocationLegend，Canvas 自绘）、`LineChart.kt`（SnapshotLineChart，Canvas 自绘 + 点选 tooltip）。
- **二次确认对话框**：`ConfirmDialog` 在 `Components.kt` 内；删除持仓/删除组合使用它。
- **页面命名**：`holdingadd/AddHoldingScreen.kt`（不是 Sheet，是独立路由页）、`portfolio/PortfolioManageScreen.kt`、`holdingdetail/HoldingDetailScreen.kt`、`asset/AssetDetailScreen.kt`、`settings/SettingsScreen.kt`、`aidiagnosis/AiDiagnosisPlaceholderScreen.kt`。
- **导航**（`navigation/Routes.kt` + `AppNavHost.kt`）：
  - 四个 Tab 路由：`home` / `health` / `ai` / `settings`；底部 `NavigationBar` 只在四个 Tab 路由显示（二级页隐藏）。Tab 切换：`popUpTo(graph.findStartDestination().id){saveState=true}; launchSingleTop=true; restoreState=true`。
  - 二级页：`addHolding?portfolioId={portfolioId}`（nullable String，默认 null）、`holding/{portfolioId}/{holdingId}`、`asset/{symbolKey}`、`portfolio/manage?portfolioId={portfolioId}`（nullable，默认 null，null 表示新建）。参数用 `Uri.encode` 编码。
  - 二级页操作成功 → `previousBackStackEntry.savedStateHandle.set("data_changed", true)` 与 `set("toast", "...")` → `popBackStack()`；首页 `HomeScreen` 通过 `entry.savedStateHandle.getStateFlow(...)` 收 flag，展示 Snackbar 并 `onEventsConsumed()` 清掉。
  - 401：`AppViewModel` 暴露 `authEventBus.events` → `PortfolioAppRoot` 的 `LaunchedEffect` 收到后 `navigate(settings)`（tab 方式）+ Snackbar「登录已失效，请重新填写 Token」。
- **HomeScreen 签名**：`HomeScreen(onOpenSettings, onOpenAddHolding:(String)->Unit, onOpenManagePortfolios:(String?)->Unit, onOpenHolding:(String,String)->Unit, onOpenAsset:(String)->Unit, dataChanged:Boolean, toastMessage:String?, onEventsConsumed:()->Unit, modifier, vm)`；`HomeViewModel` 另外提供 `onScreenShown()`（从二级页回来时静默刷新）与 `pollOnce()`（30s 前台轮询，只调 GET overview/summary）。
- **HealthScreen 签名**：`HealthScreen(onOpenSettings, modifier, vm)`；`HealthViewModel` 提供 `onScreenShown()`、`selectPortfolio(id)`、`selectDays(days)`（30/90/180）、`recordSnapshot()`（`POST snapshots` 后重拉列表）、`refresh()`（`POST refresh`）、`pollOnce()`。
- **设置 → 主题联动**：`MainActivity` 注入 `SettingsRepository`，`PortfolioTheme(redUpGreenDown = settings.redUpGreenDown)` 包住 `PortfolioAppRoot()`，配色切换即时生效（`LocalPnlColors` 通过 `staticCompositionLocalOf` 下发，所有 PnL 文本用 `LocalPnlColors.current.colorFor(value)` 或 `PnLText`）。
- **添加持仓**（`AddHoldingViewModel`）：`start(preferredPortfolioId)` 取 `portfolios(currency) ?: overview(currency).data.portfolios` 并读 `cachedSummary` 的 holdings 得 `existingSymbolKeys` → 选中已在持仓里的标的时提示「当前组合已持有该标的：再次添加会合并数量，并按加权平均重算成本价」；搜索 `queryFlow.debounce(300).distinctUntilChanged().collectLatest`；`submit()` 在 `submitting` 时忽略重复点击，成功回调 `onSuccess(merged: Boolean)` → toast「已合并到现有持仓」/「已添加持仓」。
- **持仓详情**（`HoldingDetailViewModel`）：`SavedStateHandle` 取 `portfolioId`/`holdingId`；先 `cachedSummary ?: summary` 找持仓，再 `assetRepository.detail(symbolKey)` 补充行业/行情时间/来源；`updateHolding(quantity?, avgCost?, onDone)` 仅提交有改动的字段（null=不改），成功后重拉 summary；`deleteHolding(onDeleted)`；`updateSector(sector, onDone)` 调 `PATCH /assets/{symbolKey}` 并更新 detail（行业来源为 `manual` 时 UI 标「（手动修正）」）。
- **资产管理页**（`AssetDetailViewModel`）：用于「全部资产」视图里 `id=null` 的合并持仓——只读 + 「修改行业分类」；不提供改数量/成本（提示用户到具体组合里的持仓详情修改）。
- **组合管理**（`PortfolioViewModel`）：`portfolioId` 为空=新建（默认基准币种 CNY）；非空=编辑（从 `portfolios(currency)` 预填）；名称 trim 后 1..64 字符；删除前 `ConfirmDialog` 警告「将同时删除该组合的全部持仓与历史快照，且不可恢复」，删除成功后若 `settings.selectedPortfolioId == id` 则置空。
- **设置**（`SettingsViewModel`）：保存/测试连接前先 `persistConnection()`：`normalizeBaseUrl` 校验 → `setBaseUrl`（地址变化则 `portfolioRepository.invalidateAll()`）→ 若 token 输入框非空则保存并清空输入框；测试连接 = 保存连接 + `marketRepository.healthz()` + `marketRepository.status()`（401 → 「服务器可达，但 Token 无效或未填写」；网络失败 → 「无法连接服务器，请检查地址与网络」）；「立即刷新全部行情」→ `POST /market/refresh`（`refreshAll(null)`）→ 失效缓存 + `DataChangeBus.notifyChanged()` → Snackbar「已刷新 N 个标的」；「清除本地缓存」→ `invalidateAll()` + 通知刷新。
- **AI 诊断 Tab**：`AiDiagnosisPlaceholderScreen(onOpenHealth)` 静态占位页（文案：第一版暂不提供，后续版本将基于组合结构/集中度/资产配置生成诊断建议，不构成投资建议；按钮「先看看组合体检」）。

### 16.3 数据层实现要点（给改接口的人）

- `PortfolioRepositoryImpl.call { }`：捕获 `Throwable` → `ErrorMapper.from(t, json)` → 若 `Unauthorized` 则 `authEventBus.notifyUnauthorized()` → `throw e`；其余 Repository 的私有 helper `apiCall` 同逻辑（`AssetAndMarketRepositories.kt`）。
- `PortfolioRepository.refreshOverview(currency)` 返回 `Pair<Cached<Overview>, MarketRefreshResult>`（先 `POST /market/refresh`，再 `GET /portfolios/overview`）；`refreshSummary(portfolioId,currency)` 调 `POST /portfolios/{id}/refresh?currency=` 并写回缓存。`cachedSummary` / `portfolios` 为同步读 Room 缓存的挂起函数（不触网）。
- `MarketRepository.healthz()` 调 `GET healthz`；`status()` 调 `GET /api/v1/market/status` → `MarketStatusSnapshot`；`refreshAll(portfolioId: String? = null)` 调 `POST /api/v1/market/refresh`（body `{}` 或 `{portfolio_id}`）。
- 所有 DTO 数值字段均为 `String`，`DtoMappers` 统一 `toBigDecimalOrNull()`（缺失/空为 null，`dec()` 缺省 `BigDecimal.ZERO`）；时间用 `OffsetDateTime.parse(...).toInstant()`，失败回退 `Instant.parse`，再失败为 null。

### 16.4 已知待办（Android 侧）

1. 尚未在真机/模拟器上做 UI 手测（本轮只完成编译 + JVM 单测）；首次真机联调重点看：主题跟随系统暗色（当前 `PortfolioTheme` 固定浅色）、软键盘遮挡、长列表滚动性能。
2. 规划中的 `PortfolioApiTest`（MockWebServer 校验 Authorization 头/路径编码/DynamicBaseUrl 重写）与 `HomeViewModelTest`/`HealthViewModelTest`（假 Repository + 协程测试）未写，列入 V1.1。
3. 未做深色模式、未做 App 图标定制（目前用系统默认图标）、未做 R8 混淆（release 默认不混淆）。
4. `HomeScreen`/`HealthScreen` 的前台轮询写在 `LaunchedEffect` + `lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED)` 内：`while (isActive) { delay(30_000); vm.pollOnce() }`；`pollOnce()` 自己判断是否盘中/是否有 loading 再决定调哪个 GET，App 退到后台（< STARTED）自动暂停——未引入 WorkManager。

## 17. v2.0.0 家庭资产模块落地记录（as-built，2026-12-22）

设计与界面标注见 `docs/09-家庭资产模块设计.md`；接口见 `docs/05` §8；表结构见 `docs/04` §9。

### 17.1 导航与入口

- `Routes.kt`：新增 `ASSETS="assets"`、`ASSET_DETAIL="assets/detail"`、`ASSET_TREND="assets/trend"`；`bottomTabRoutes = {HOME, ASSETS, AI, SETTINGS}`。
- `AppNavHost.kt`：底部 Tab `组合(Home) / 资产(List) / AI 诊断(Star) / 设置(Settings)`；`HEALTH` 从 Tab 路由改为二级 `composable(Routes.HEALTH)`，`HealthScreen(onOpenSettings, onBack = { navController.popBackStack() })`；`HomeScreen` 新增 `onOpenHealth = { navController.navigate(Routes.HEALTH) }`；`AiDiagnosisPlaceholderScreen.onOpenHealth` 改为 `navigate(Routes.HEALTH)`；新增 `ASSETS` / `ASSET_DETAIL` / `ASSET_TREND` 三个 composable（明细页「查看组合」会先 `popBackStack()` 再 `navigateTab(HOME)`）。
- `HealthScreen`：新增 `onBack: (() -> Unit)? = null`，标题行左侧在有 `onBack` 时显示返回 `IconButton`（未配置服务器分支同样带返回）。
- `HomeScreen`：新增 `onOpenHealth` 参数并透传 `HomeContent`；`SummaryHeroCard` 之后、仅 `!empty` 时插入 `item(key="health_entry") { HealthEntryCard(health = state.overview?.health ?: state.summary?.health, onClick = onOpenHealth) }`。环颜色 `gradeColor`：A `DownGreen`、B `PrimaryBlue`、C `WarningYellow`、D `UpRed`。

### 17.2 数据层

- DTO（`data/api/Dtos.kt`）：`FamilyAssetItemOutDto` / `FamilyAssetCategoryOutDto` / `FamilyAssetInvestmentOutDto` / `FamilyAssetHintsOutDto` / `FamilyAssetSummaryOutDto` / `FamilyAssetItemDto` / `FamilyAssetSnapshotOutDto` / `FamilyAssetSnapshotListOutDto`（Retrofit 路径 `/api/v1/family-assets/...`，`@Body` 用 `FamilyAssetItemDto`）。
- 领域（`domain/model/Models.kt`）：`enum class FamilyAssetCategory(key,label,isLiability)`，`fromKey`、`manualCategories = [CASH, BIG_ASSET, OTHER, LIABILITY]`；`FamilyAssetItem`、`FamilyAssetCategorySummary`、`FamilyAssetSnapshot`、`FamilyAssetSummary`（`isEmpty`、`category(key)`、`itemsOf(cat)`）。
- `FamilyAssetRepository`（`domain/repository/Repositories.kt`）+ `FamilyAssetRepositoryImpl`（`data/repository/FamilyAssetRepositoryImpl.kt`，`@Singleton`）：`summary(): Cached<FamilyAssetSummary>` 缓存键 `familyAssets:summary`，写操作 `createItem/updateItem/deleteItem` 成功后失效前缀 `familyAssets:` 并 `dataChangeBus.notifyChanged()`；`snapshots(limit=24)` 不缓存。Hilt 绑定在 `core/di/DiModules.kt::RepositoryModule`。

### 17.3 页面层（`feature/familyasset/`）

- `FamilyAssetViewModel`（`@HiltViewModel`）：`FamilyAssetUiState { initialized, loading, refreshing, saving, unconfigured, summary, fromCache, cacheSavedAt, errorMessage }`；监听 `settingsRepository.settings`（配置变化/首次 loaded 时 load，未配置清空并 `unconfigured=true`）、`dataChangeBus.events`（静默 reload）；`load()` 先读 `cachedSummary()` 秒显再 `summary()`；`onScreenShown()`、`reload()`、`refresh()`、`saveItem(editingId?, category, name, amount, currency, note)`（`saving` 防抖，消息通道 `messages` 发「已添加/已保存/保存失败：…」）、`deleteItem(id)`。
- `FamilyAssetComponents.kt`：`EditTarget(item?, category)`、`categoryColor(key)`、`formatMonthLabel("2026-12")`、`MASK="••••••"`、`NetWorthHeroCard`、`AssetCompositionCard`（含 `CompositionBar`）、`CategoryRowsCard`、`TrendEntryCard`、`EmptyGuideCard`、`AddItemButton`、`FamilyAssetEditSheet`（`ModalBottomSheet`，名称/分类胶囊（编辑只读）/金额 `sanitizeDecimalInput+parsePositiveDecimal`/CNY·USD 胶囊/口径灰字/备注/错误提示/删除+保存按钮）、`NetWorthLineChart`（Canvas 折线 + 渐变填充 + 末点圆点）。
- `FamilyAssetScreen.kt`：顶部「家庭资产」+「隐藏金额/显示金额」胶囊（`rememberSaveable` 仅本页生效）；状态分支同首页（未初始化/未配置/ErrorFull/loading/PullToRefreshBox）；LazyColumn：Hero → 空态引导卡 或（有房无贷 Banner → 构成卡 → 分类明细卡 → 趋势入口 → 添加按钮 → 脚注）；分类明细点投资行 `onOpenPortfolios`，其余 `onOpenDetail`。
- `FamilyAssetDetailScreen.kt`：自绘顶栏（返回 +「资产明细」+「＋ 添加」）；复用 `FamilyAssetViewModel`；按 `FamilyAssetCategory.entries` 渲染：投资 → `InvestmentGroupCard`（只读，点击 `onOpenPortfolios`），其余 → `CategoryGroupCard`（合计 + `ItemRow` 列表或「还没有记录 ＋ 添加」，点击条目弹编辑）；底部添加按钮；`ConfirmDialog` 删除确认；编辑弹层「删除」→ 进入确认。
- `FamilyAssetTrendScreen.kt`：内含 `FamilyAssetTrendViewModel`（`load()` 调 `repository.snapshots(24)`）；顶栏返回；空态 / 错误重试 / 图表卡（近 N 个月、最新净资产、本月变动、`NetWorthLineChart`、起止月份）/ 每月快照倒序列表（首期显示「首期」）/ 脚注。
- 校验：重新跑 `$env:JAVA_HOME='D:\Software\Android Studio\jbr'; cd D:\Project\Test1\android; .\gradlew.bat :app:testDebugUnitTest :app:assembleDebug --console=plain` 成功（仅 `Icons.Filled.ArrowBack` / `Icons.Filled.List` 的 AutoMirrored 弃用警告）。

## 18. v1.18.0 Obsidian Glass 深色玻璃拟态改版记录（2026-12-22）

设计稿来源 `docs/design/`（`README_AI_HANDOFF.md` / `04_design_tokens.json` / `05_ui_component_tree_for_ai.json` / `01_design_preview.html`）。本次**只改展示层（主题、共享组件、首页与家庭资产页布局）**，ViewModel、领域模型、Repository、接口契约、业务计算全部未改。

### 18.1 主题与依赖
- `gradle/libs.versions.toml` + `app/build.gradle.kts`：新增 `dev.chrisbanes.haze:haze:1.1.1`（API 31+ 背景模糊；<31 降级为半透明渐变底，不调用 hazeChild）。versionCode 25、versionName 1.18.0。
- `core/ui/theme/Color.kt`：`DarkAppColors` 换成 Obsidian 深色色板（pageBg #070B14 / surface #0F172A / heroStart #1E2D4A / heroEnd #0E1626 / upRed #FB7185 / downGreen #34D399 / brandSky #38BDF8 / brandDeep #2A82E4 / glass* 半透明玻璃层 / aurora* 极光 / rim* 镜面描边 / risk* 预警条 / badge* 标的徽标 / chartColors 8 色）；`LightAppColors` 保留但 Theme 固定深色（`darkTheme = true` 默认值）。
- `core/ui/theme/Type.kt`：新增 `TNUM_FEATURE = "tnum"` 与 `TextStyle.tnum()`，`PortfolioTypography` 全部加等宽数字；新增 `ObsidianType`（PageTitle 26 / HeroInteger 36 / HeroDecimal 21 / HeroCurrency 23 / SectionTitle 15 / CardTitle 14.5 / MetricValue 14.5 Bold 等）。
- `core/ui/theme/Theme.kt`：默认深色 + `PnlColors` 默认 Dark（红涨绿跌不变量不变）。

### 18.2 共享组件（`core/ui/components/Glass.kt` 新建）
- `LocalHazeState` / `rememberBackdropBlurEnabled()`；`AmbientAuroraBackground`：pageBg + 三团 radial 极光（蓝 / 青 / 靛，低透明度渐变到同色 alpha 0），作为全屏唯一 haze source。
- `LiquidGlassCard`：普通卡（glassCard 底 + 竖向镜面描边 + blur 18dp）/ hero 卡（渐变玻璃底 + 对角描边 + shadow 14dp + blur 24dp）；`SDK_INT < 31` 或 `LocalHazeState == null` 时只画半透明渐变，不注册 hazeChild（满足 haze「source 与 child 不能互为祖先/后代」硬约束：source 只在根布局，卡片一律是兄弟节点的 child）。
- `FloatingGlassBottomNav` + `GlassNavItem` + `GlassIcons`（自绘 ImageVector：Portfolio / Assets / Sparkle / Settings / Eye / EyeOff / Info / Plus / Sliders）。
- 小件：`GlassCapsule`、`GlassCircleIconButton`、`PnLPill`、`StatusDot`、`brandGradientBrush()`、`allocationGradient(index)`、`tagColorFor(kind)`。
- `Components.kt`：`StatusChip` / `FilterPill` 改 Obsidian 玻璃胶囊；`AppCard` 改为委托 `LiquidGlassCard`；`SectionTitle` 用 `ObsidianType.SectionTitle`。
- `navigation/AppNavHost.kt`：根 `Box` 放 `AmbientAuroraBackground(haze)` + 透明 `Scaffold`；底部导航改 `FloatingGlassBottomNav`（悬浮、高 64dp、圆角 32dp）；Tab 页 LazyColumn 底部 padding 104dp 避免被 Dock 遮挡。二级页面 Scaffold 全部改透明（Article 文章 WebView 页保留不透明底）。

### 18.3 首页「我的组合」（`feature/home/HomeScreen.kt` 展示层重构，签名与逻辑不变）
- 顶栏：PageTitle + FX 玻璃胶囊（USD/CNY）+ 圆形「＋」玻璃按钮；组合筛选左横滑 `FilterPill`、右侧「管理」。
- `SummaryHeroCard`：hero 玻璃卡（24dp / 20dp），主金额 ¥ + 整数 36sp + 小数弱化；0.5dp 分隔；左列「今日盈亏」（逐市场分列不相加）+ 右列「累计总收益」，各带涨跌幅胶囊。
- `HealthEntryCard`：「组合体检」+ 54dp 渐变环 + 等级徽章 + 预警摘要 + 「查看体检 ›」。
- 持仓标的合并为单张玻璃卡：左徽标+代码 / 占比+权重条；右市值 + 今日贡献；行间 0.5dp 分隔；排序仍为「市值 · 今日贡献」。
- 已实现盈亏压成一行「已实现盈亏 ⓘ …金额 修改」，ⓘ 展开深色玻璃 tooltip。
- 持仓动态：标题 + 筛选胶囊（全部/新闻/社区/评级/分红/风险）+ 紧凑风险预警条（体检 warnings：rgba(251,113,133,.09) 底、1dp 描边、3dp #F43F5E 竖条、「风险」标签、标题、体检›）；体检类 warning 不再在统一资讯流里重复出现，「提醒」类 warning 保留在流内；统一资讯流单卡 + 0.5dp 分隔；展开/收起与免责声明保留。

### 18.4 家庭资产（`feature/familyasset/`）
- `FamilyAssetComponents.kt`：`NetWorthHeroCard`（家庭净资产 (CNY) + 本月变动胶囊 + 主金额整数/小数拆分 + 三列指标 1.35 : 0.95 : 0.9 权重、第三列右对齐、11.5sp 标签 / 14.5sp Bold tnum 值）；`AssetCompositionCard`（210dp 发光环形图：20dp 环宽、8° 间隙、圆头、每段渐变 + 外晕，单段整圈 sweep 渐变；环心「总资产」+ 紧凑金额；结构化图例：色点 + 类别名 + 占比胶囊 + 紧凑金额 + 4dp 占比进度条）；`CategoryRowsCard`（玻璃卡 + 36dp 分类图标块 14% 底色 + 名称/占比 + 金额 + 原有子行明细，新增可选 `onOpenAll` 显示「查看全部 ›」）；`TrendEntryCard`、`EmptyGuideCard`、`AddItemButton`（品牌渐变胶囊）、`FamilyAssetEditSheet`（逻辑与校验原样）、`NetWorthLineChart` 适配新主题。
- `FamilyAssetScreen.kt`：透明 Scaffold，移除 PageBackdrop；顶栏 PageTitle + 隐私玻璃胶囊（Eye/EyeOff 图标 + 隐藏金额/显示金额，`rememberSaveable` 仅本页生效）；内容底部 padding 104dp、节距 16dp；分类明细卡右上「查看全部 ›」→ `onOpenDetail`。

### 18.5 校验
- `:app:testDebugUnitTest :app:assembleDebug` 成功，38 个 JVM 单测全绿；APK 已复制到 `dist/app-debug.apk`（versionCode 25 / versionName 1.18.0）。
- 未在真机/模拟器手测：重点看 Android 12+ 玻璃模糊性能与返回手势下的 Dock 位置、Android 8–11 降级观感、极长金额（¥ 整数 36sp）是否截断。
### 18.6 v1.18.1 动态液态玻璃升级（2026-12-22）
在 §18 静态玻璃基础上补齐 iOS 26「Liquid Glass」的动态质感（仅 `core/ui/components/Glass.kt` + 新增 `LiquidGlass.kt`，业务代码零改动）：
- **`LiquidGlass.kt`（新建）**：`rememberDeviceTilt()` 监听加速度计（低通平滑、无传感器/模拟器恒为 0，`DisposableEffect` 注销）；`rememberLiquidGlassDynamics(trackTouch)` 汇总倾斜、按压弹簧（`spring(dampingRatio=0.42)` 欠阻尼回弹）与扫光相位（10.5s 循环，每张卡随机相位错开）；`Modifier.liquidTouch(state)` 只观察不消费指针事件，记录触点位置与按下状态（放在 `clickable` 之后的内层，滚动/点击不受影响）；`DrawScope.drawLiquidGlassOverlay(...)` 统一绘制液态玻璃表面叠层：① 厚度体积感（靠光侧通透/背光侧压暗）② 贴边三层内反射光晕（14/9/5dp 递减）+ 1.2dp 锐利镜面边 + 青/品红色散 ③ 随倾斜漂移的环境柔光团 ④ 斜向缓慢流动的扫光带 + 锐利高光线 ⑤ 触点「液滴」光晕（白 + 品牌蓝径向渐变，随弹簧消散）。所有逐帧数值只在 `graphicsLayer`/`drawBehind` 绘制阶段读取，不触发重组。
- **`Glass.kt`**：`AmbientAuroraBackground` 三团极光加入缓慢漂移 + 呼吸缩放 + 一颗游走青色光球 + 16 个微闪星点（24s 循环，给 Haze 模糊提供持续流动的背景）；`LiquidGlassCard` 接入倾斜反光/扫光/按压回弹（scaleX 0.982 / scaleY 0.968）/触点光晕，点击改用 `indication = null` 的自定义按压反馈；`FloatingGlassBottomNav` 激活胶囊改为 `animateDpAsState` 弹簧滑动（damping 0.62）、选中图标放大回弹，Dock 本体也有扫光与倾斜反光；`GlassCapsule`、`GlassCircleIconButton` 增加按压回弹（`clickable(indication = null)`）与液态叠层。
- 版本：versionCode 26 / versionName 1.18.1；`:app:testDebugUnitTest :app:assembleDebug` 成功，38 个 JVM 单测全绿，APK 已更新到 `dist/app-debug.apk`。
- 真机注意：倾斜反光依赖加速度计（模拟器恒定不动）；若低端机帧率吃紧，可把 `LiquidGlass.kt` 中 `rememberDeviceTilt` 的 `SENSOR_DELAY_UI` 调低或去掉扫光动画。
### 18.7 v1.18.2 去掉流动扫光，改为「滚动穿过玻璃」的动态模糊（2026-12-22）
- **去掉自走的流动光**：`LiquidGlass.kt` 删除扫光带相位（`rememberInfiniteTransition` / `sheen`）与 `drawLiquidGlassOverlay` 中的斜向扫光带，只保留交互驱动的效果（倾斜反光、按压液滴光晕与弹簧回弹）；`AmbientAuroraBackground` 恢复静止三团极光（去掉漂移 / 呼吸 / 游走光球 / 星点）；倾斜值量化到两位小数，静止时不产生逐帧重绘。
- **滚动穿过玻璃的动态模糊**：`Glass.kt` 新增 `LocalContentHazeState`——以页面内容层（`AppNavHost` 中 `NavHost` 的 `Modifier.haze(contentHazeState)`）为第二 Haze 源，与极光源互为兄弟节点（互不为祖先，满足 Haze 约束）：
  - 新增 `GlassScrollHeader(scrolled, …)`：吸顶玻璃标题栏，`hazeChild` 实时模糊从下方滚过的卡片 / 文字；列表在顶部时完全透明（`scrolled=false` 与极光无缝），一开始滚动 240ms 淡入 46% 页底色与底边高光，底部圆角 28dp。
  - `FloatingGlassBottomNav` 改用内容源（无该源时退回极光源），模糊半径 28dp、底色透明度 0.58；滚动时列表卡片从 Dock 下方穿过被实时晕开。
  - `HomeScreen` / `FamilyAssetScreen` 重排为 `Box { 滚动内容(带 header 高度 topInset) + GlassScrollHeader{ 标题栏内容 } }`，`LazyListState` 提升到页面层驱动 `scrolled`；家庭资产的缓存 Banner 移入列表首项随列表滚动。页面逻辑、ViewModel、数据层未改。
- 版本：versionCode 27 / versionName 1.18.2；`:app:testDebugUnitTest :app:assembleDebug` 成功，38 个 JVM 单测全绿，APK 已更新到 `dist/app-debug.apk`。
- **滚动速度驱动的「迎光」与惯性（同一 v1.18.2 追加）**：`LiquidGlass.kt` 新增 `GlassScrollState`（全局滚动速度，px/frame）、`LocalGlassScrollState`、`GlassScrollTracker(listState)`（`withFrameNanos` 逐帧采样 `LazyListState` 可见项偏移，平滑 + 0.78/帧 衰减，停手即归零）；`AppNavHost` 创建并下发，`HomeScreen` / `FamilyAssetScreen` / `HealthScreen` 三个 LazyColumn 接入。玻璃卡片在 `graphicsLayer` 中按速度做轻微纵向拉伸（±2%）与滞后位移（±6px，像被列表「带了一下」）；`drawLiquidGlassOverlay` 的光线方向、柔光团位置随滚动方向偏移，迎向滚动方向的边泛起速度驱动的高光带（上滑亮上边、下滑亮下边，停下即消失）；Dock 随滚动轻微压扁（scaleY −4.5%）并上浮 2.5dp，停下回位。
- **边缘收细**：内反射光晕 14 / 9 / 5dp → 6 / 3 / 1.5dp，镜面细边 1.2dp → 0.8dp，卡片描边 1dp → 0.75dp，Dock 描边 0.8dp，边缘更利落。
- 追加后重新校验：`:app:testDebugUnitTest :app:assembleDebug` 成功，38 个 JVM 单测全绿，APK 已更新到 `dist/app-debug.apk`。
### 18.8 v1.18.3 启动闪退修复（2026-12-22）
- 根因：§18.7 把 `contentHazeState` 的 `Modifier.haze(...)`（Haze blur source）挂在 `NavHost` 上，而吸顶玻璃标题栏 `GlassScrollHeader`（`hazeChild(contentHazeState)`）位于 `NavHost` 内部 —— 成为 source 的后代，触发 Haze 运行时硬约束 `IllegalArgumentException: Layout nodes using Modifier.haze and Modifier.hazeChild can not be descendants of each other`，启动进入首页第一帧即崩溃。
- 修复：`AppNavHost` 去掉 NavHost 上的 `.haze(contentHazeState)`；`Glass.kt` 新增 `Modifier.glassContentHazeSource()`（仅 API 31+ 且存在 contentHaze 时挂 `Modifier.haze(contentHaze)`），改由 `HomeScreen` / `FamilyAssetScreen` 的 `LazyColumn` 本体作为内容源；吸顶标题栏（同级兄弟）与悬浮 Dock（NavHost 之外）仍是 `hazeChild`，满足「source 与 child 互不为祖先/后代」。其余来源（极光 `hazeState`）不变。
- 校验：`:app:testDebugUnitTest :app:assembleDebug` 成功，38 个 JVM 单测全绿；versionCode 28 / versionName 1.18.3，APK 已更新到 `dist/app-debug.apk`。
### 18.9 v1.18.4 标题栏离状态栏太远（重复状态栏 inset）修复（2026-12-22）
- 根因：`AppNavHost` 外层 `Scaffold` 的 `innerPadding` 已包含状态栏 + 导航栏 inset（`NavHost` 上做了 `padding(innerPadding)`），但页面内部的 `Scaffold`（HomeScreen / FamilyAssetScreen 等，均为默认 `contentWindowInsets = systemBars`）又各自加了一遍状态栏 inset —— 两层叠加，标题栏比正常位置低了约一个状态栏高度。
- 修复：`AppNavHost` 中 `NavHost` 的 modifier 改为 `Modifier.padding(innerPadding).consumeWindowInsets(innerPadding)`（`androidx.compose.foundation.layout.consumeWindowInsets`）。外层已处理的 inset 被消费后，内层 `Scaffold` 计算 `innerPadding` 时自动扣减为 0，全 App 只保留一层状态栏 / 导航栏留白；`ArticleScreen`（本来就 `contentWindowInsets = 0` 依赖外层）与无 `Scaffold` 的页面不受影响。
- 校验：`:app:testDebugUnitTest :app:assembleDebug` 成功，38 个 JVM 单测全绿；versionCode 29 / versionName 1.18.4，APK 已更新到 `dist/app-debug.apk`。
### 19. v1.19.0 纯白 + 边缘玻璃改版（参考酷安 App，2026-12-22）
- 视觉方向：废弃 Obsidian 深色极光，改为**纯白背景 #FFFFFF + 白色卡片 + 清爽绿强调色 #16A34A**（酷安式干净扁平）；玻璃质感只保留在**边缘**。
- 主题：`Color.kt` 重写为唯一浅色色板（`LightAppColors`，`DarkAppColors` 指向同一份；hero/card/dock 底色都是白，aurora 全透明）；`Theme.kt` 固定使用 `lightColorScheme`（绿 primary、白 surface），弹窗/底部面板同步变浅色；`brandGradientBrush` 改绿渐变 `#2BB673 → #16A34A`，`allocationGradient` 改浅→本色（白底更清透）。
- 卡片（`Glass.kt` `LiquidGlassCard`）：去掉 Haze 实时模糊与强投影，纯白底 + 0.7dp 极淡边框 + 轻投影（2~4dp）；滚动不再拉伸变形，只保留极轻位移（`sv*0.04`）与按压回弹。
- 底部 Dock（`FloatingGlassBottomNav`）：与普通卡片同款白色胶囊 + 极淡边框 + 轻投影（去掉 28dp 模糊 / 玻璃深底）；选中胶囊为浅绿白小胶囊，弹簧滑向选中项；列表滚动时 Dock 边缘迎光并轻微上浮（`scaleY 1-0.02k`）。
- 边缘玻璃叠层（`LiquidGlass.kt` `drawLiquidGlassOverlay` 重写）：只画贴边效果——背光侧极淡冷灰厚度影、2.2/1.1dp 两层内反射（白 → 冷蓝 `#60A5FA` → 淡紫 → 品牌绿微色散）+ 0.6dp 镜面边、滑动时迎风边冷色高光带（`0.18*|scrollNorm|`）、按压处很淡的白/绿光斑。
- 吸顶标题栏（`GlassScrollHeader`）：改为直角、18dp 轻模糊、滚动态淡入白色 78% 底 + 0.8dp 浅灰分隔线；背景 `AmbientAuroraBackground` 只画纯白。
- 其余组件：`StatusChip`/`FilterPill`/`GlassCapsule`/`tagColorFor` 改浅色参数；`HomeScreen`、`FamilyAssetComponents` 中面向深底的白色/深蓝硬编码（分隔线、进度条轨道、tooltip、图表轨道、面板拖条等）改为浅色 token。
- 校验：`:app:testDebugUnitTest :app:assembleDebug` 成功，38 个 JVM 单测全绿；versionCode 30 / versionName 1.19.0，APK 已更新到 `dist/app-debug.apk`。
### 19.1 v1.19.1 卡片上边线 / 底部 Dock 玻璃 / 整屏滑到状态栏（2026-12-22）
- 卡片边线：`LiquidGlassCard` 与 Dock 的边框渐变顶部由纯白改为 `#DDE1E7 → #E6E9EE → CardBorder`，主资产卡等顶部卡片的白底上边框清晰可见。
- 底部 Dock 玻璃：重新挂上 `hazeChild`（10dp 轻模糊，内容层 `LocalContentHazeState` 为源），底色改 72% 透明白 `0xB8FFFFFF`，列表从 Dock 下方滑过时可见被模糊的淡影；`drawLiquidGlassOverlay` 滑动迎光带基础强度提到 0.26（Dock strength 1.45），滚动时 Dock 顶部/底部边缘泛起明显冷色/淡绿高光带，并轻微压扁上浮（`scaleY 1-0.03k`、`-1.5dp`）。
- 整屏滚动到状态栏：`AppNavHost` 外层 `Scaffold` 的 `contentWindowInsets` 改为 `WindowInsets.navigationBars`（顶部状态栏不再由外层留白）；`HomeScreen` / `FamilyAssetScreen` 的 `Scaffold` 设 `contentWindowInsets = WindowInsets(0,0,0,0)` 整屏延伸到状态栏下，`GlassScrollHeader` 内容加 `statusBarsPadding` 且滚动时底边加冷色/淡绿动态高光带（受 `GlassScrollState` 速度驱动）；`MainActivity` 用 `SystemBarStyle.light` 固定状态栏深色图标；`ArticleScreen` 恢复默认 insets，`PerformanceScreen` / `AiDiagnosisPlaceholderScreen` 补 `statusBarsPadding`。
- 校验：构建成功，38 个 JVM 单测全绿；versionCode 31 / versionName 1.19.1，APK 已更新到 `dist/app-debug.apk`。
### 19.2 v1.19.2 收敛绿色强调色 + 持仓右侧改现价/涨跌幅（2026-12-22）
- 降低绿色占比：`ChipDark` 改墨黑 `#111827`（主按钮、分段选中、空白态按钮变中性墨色），`PrimaryBlue` 改链接蓝 `#2563EB`（文字链接、确认按钮、净值和得分图表）；筛选胶囊 / 分类选择胶囊选中态改墨黑胶囊；首页排序选中改深色文字、健康徽章改蓝、权重条改蓝渐变；绿色只保留在「＋」圆钮、绿色渐变主 CTA（开始盘点 / 添加条目 / 保存）与底部 Dock 选中态。
- 首页「持仓标的」行右侧：由「市值 + 今日贡献」改为「当前股价（`holding.lastPrice`，按币种符号格式化）+ 今日涨跌幅（`holding.todayPnlPct`，红涨绿跌着色）」，无涨跌幅数据显示「—」。
- 校验：构建成功，38 个 JVM 单测全绿；versionCode 32 / versionName 1.19.2，APK 已更新到 `dist/app-debug.apk`。
### 19.3 v1.19.3 配色收敛为「黑白灰 + 单一蓝」（2026-12-22）
- 问题：绿色品牌色与 A 股「绿跌」语义冲突，再叠加蓝链接、彩色徽标、多色图表、红绿胶囊，整体偏乱。
- 新配色规则：界面结构全部黑白灰（#111827 / #6B7280 / #9CA3AF / #F3F4F6 / #E8EAEE / #FFFFFF）；**蓝色 #2563EB 是唯一功能强调色**（文字链接、确认按钮、盘中状态、净值/得分图表、主按钮为墨黑渐变 #111827→#374151、Dock 选中胶囊浅灰白）；**红/绿只用于涨跌数据**（红涨 #E21E47 / 绿跌 #0E9F6E），风险标签仍用红、提醒用琥珀色。
- 具体：`brandSky` 改墨黑 #111827（+圆钮、Dock 激活图标）、`brandDeep` #374151、`brandGradientBrush` 墨黑渐变、`primaryBlue` #2563EB、`liveDot` #2563EB、三大市场徽标（US/CN/ETF）与分红标签统一浅灰底深灰字、`chartColors`/`ChartPalette` 统一蓝色系 + 灰阶、信息流标签除风险/提醒外统一灰底、体检 A 级改墨黑、Dock 选中胶囊改中性灰白、玻璃叠层色散只保留冷蓝。
- 校验：构建成功，38 个 JVM 单测全绿；versionCode 33 / versionName 1.19.3，APK 已更新到 `dist/app-debug.apk`。
### 19.4 v1.19.4 Hero 金额统一色 / 半透明 Dock / 整卡边缘按压反馈（2026-12-22）
- Hero 主金额：`textDecimal` 由 0x99111827 改实色 #111827，`$` / `¥` 币种符号由 0.68 透明度改 TextPrimary，整数、小数、符号完全同色（首页总资产、家庭资产净值卡）。
- 底部 Dock 改半透明白（0x99FFFFFF ≈ 60%，Haze 模糊 16dp），内容从下方滑过时透出模糊淡影。
- 按压反馈：`drawLiquidGlassOverlay` 点击时先铺一层整卡冷灰压暗 + 顶部高光（由卡片 `clip(shape)` 裁成圆角、覆盖到卡片边缘），再叠加扩散到整卡的触点液滴光斑；`InvestmentGroupCard` 改走 `AppCard(onClick=…)` 统一液态按压反馈，不再用默认水波纹。
- 构建成功，38 单测全绿；versionCode 34 / versionName 1.19.4。
### 19.5 v1.19.5 资产构成卡改回实心饼图（2026-12-22）
- 按用户要求把「资产构成」卡从环形图 + 图例进度条改回实心饼图：扇区内白色粗体百分比（17sp Bold），扇区外细引导线（#B8C0CC）+ 彩色圆点 + 类别名 / 金额（左右两侧排布并自动避让重叠）；去掉了环心「总资产」和下方图例进度条。
- 分类配色对齐截图：现金 = 蓝 #2563EB，投资 = 橙 #F59E0B，大额资产 #60A5FA，其他 #94A3B8（`categoryColor` 同步，分类明细图标胶囊一致）。
- 圆形界面 `CompositionDonut` / `CompositionLegendRow` 移除，改为 `CompositionPie`（Canvas，TextMeasurer 绘制文字，支持隐藏金额、任意分类数、防标签重叠）。
- 构建成功，38 单测全绿；versionCode 35 / versionName 1.19.5。
### 19.6 v1.19.6 底部 Dock 对齐酷安风格 / 强调色统一墨黑（2026-12-22）
- Dock：参照酷安 App 悬浮底栏——乳白半透明胶囊（0xB8FFFFFF ≈ 72%）+ 20dp Haze 实时模糊，选中项为半透明灰胶囊（0xE6E8EAEE → 0xE0DBDFE5，0.5dp 顶部白色高光边、极轻投影），未选中文字/图标 #4B5563，选中 = 墨黑 SemiBold。
- 强调色统一墨黑：`primaryBlue`/`accentGreen`/`glowBlue`/`liveDot` 全部改 #111827（链接「查看全部 › / 编辑 / 添加 / 查看体检 ›」、确认按钮、盘中状态文字与圆点、隐私胶囊激活态、体检得分环与权重条改为黑/灰渐变、巡检 B 级徽章改墨黑）；图表（资产饼图蓝/橙）与涨跌红绿保留。
- 构建成功，38 单测全绿；versionCode 36 / versionName 1.19.6。
### 19.7 v1.19.7 滑动玻璃效果覆盖全部组件（2026-12-22）
- 新增 `Modifier.glassEdge(cornerRadius, strength, …)`：把 `drawLiquidGlassOverlay`（边缘内反射 + 滚动迎光高光带 + 按压铺满整面的反馈）封装成可复用 Modifier，由 `LocalGlassScrollState.velocity` 驱动、`clip(shape)` 裁成圆角。
- 已补齐到所有此前只有纯色底的自绘组件：筛选胶囊 `FilterPill`、分段控件底 `SegmentedTabs`、顶部提示条 `Banner`、首页风险预警条 `RiskAlertBanner`、已实现盈亏说明浮层、体检警示卡 `WarningCard`、`FeedCard`、家庭资产涨幅胶囊、编辑面板只读分类框、加仓合并提示条。
- 现在卡片（LiquidGlassCard）、吸顶标题栏、底部 Dock、圆形 ＋ 按钮、GlassCapsule、所有胶囊/提示条/警示条在列表滑动时都有同一套随速度变化且被圆角裁边的玻璃边缘与迎光效果。
- 构建成功，38 单测全绿；versionCode 37 / versionName 1.19.7。
### 19.7 v1.19.7 滑动玻璃效果覆盖全部组件（2026-12-22）
- 新增 `Modifier.glassEdge(cornerRadius, strength, …)`：把 `drawLiquidGlassOverlay`（边缘内反射 + 滚动迎光高光带 + 按压铺满整面的反馈）封装成可复用 Modifier，由 `LocalGlassScrollState.velocity` 驱动、`clip(shape)` 裁成圆角。
- 已补齐到所有此前只有纯色底的自绘组件：筛选胶囊 `FilterPill`、分段控件底 `SegmentedTabs`、顶部提示条 `Banner`、首页风险预警条 `RiskAlertBanner`、已实现盈亏说明浮层、体检警示卡 `WarningCard`、`FeedCard`、家庭资产涨幅胶囊、编辑面板只读分类框、加仓合并提示条。
- 现在卡片（LiquidGlassCard）、吸顶标题栏、底部 Dock、圆形 ＋ 按钮、GlassCapsule、所有胶囊/提示条/警示条在列表滑动时都有同一套随速度变化且被圆角裁边的玻璃边缘与迎光效果。
- 构建成功，38 单测全绿；versionCode 37 / versionName 1.19.7。
### 19.8 v1.19.8 流畅度优化 / 持仓去徽标 / 风险可忽略（2026-12-22）
- 流畅度：
  - 设备倾斜传感器由每张玻璃卡各自注册改为全局单例 `SharedDeviceTilt`（全 App 一个加速度计监听，25Hz 采样 + 0.008 死区，静止时不写 State），消除滚动与切页时大量监听器注册/注销与每帧全屏重绘。
  - `GlassScrollState.onFrame` 将滚动速度量化到 0.5px/帧，速度变化很小时不写 State，减少滑动时所有玻璃组件的无效重绘；卡片 `graphicsLayer` 去掉随滚动速度每帧更新的 `translationY`。
  - Haze 模糊降耗：标题栏 18dp→12dp、Dock 20dp→14dp，关闭 noiseFactor。
- 首页持仓标的行去掉市场徽标（US/CN/ETF 字样），只保留代码、占比进度条、现价与今日涨跌。
- 风险预警条：在「全部」筛选下每条右侧新增「忽略」按钮；点击后该风险（按 `code|title` 记录到 SharedPreferences `home_risk_prefs`）不再出现在「全部」下；切到「风险」筛选页仍展示全部风险且不显示忽略按钮。风险数据与体检逻辑未改动。
- 构建成功，38 单测全绿；versionCode 38 / versionName 1.19.8。
### 20.0 v1.20.0 深色模式适配 + 滚动流畅度深度优化（2026-12-22）
- 深色模式（含新闻页）：
  - `Color.kt` 新增完整 `DarkAppColors`（深灰蓝底 #0B0E13 / 卡片 #14181F / 浅色文字 #F3F4F6 / 深色卡片边 / 深色 Dock 与选中胶囊 / 涨跌色提亮），并新增 `onChipDark`、`cardBorderTop/Mid`、`navPillStart/End/Highlight` 等 token；`Theme.kt` 按 `darkTheme` 动态提供浅色 / 深色 `AppColors` 与对应 Material `lightColorScheme` / `darkColorScheme`。
  - 设置页「显示」新增「外观：跟随系统 / 浅色 / 深色」，持久化到 DataStore `theme_mode`（`SettingsStore` / `SettingsRepository` / `SettingsViewModel`）。
  - `MainActivity` 解析外观模式（跟随系统时用 `isSystemInDarkTheme()`），通过 `enableEdgeToEdge` 动态切换状态栏 / 导航栏深浅图标。
  - 全项目硬编码浅色（白字配深底、#F0F2F5 轨道、#111827 选中胶囊、#FFFFFF 浮层等）统一替换为主题 token；品牌渐变按钮 / 选中胶囊文字改用 `OnChipDark` 以适配深色模式。
  - 新闻/文章页 `ArticleScreen`：外壳底色与文字使用 token；WebView 背景随主题切换，API 33+ 用 `isAlgorithmicDarkeningAllowed`、API 29~32 用 `forceDark`、API 26~28 注入兜底深色 CSS（深底浅字），切换主题即时刷新。
- 滚动 / 切页流畅度（针对 v1.19.8 仍卡顿的问题）：
  - 彻底移除运行时 Haze 实时模糊：页面内容层不再挂 `haze` 源、吸顶标题栏与底部 Dock 不再挂 `hazeChild`（`glassContentHazeSource()` 变为 no-op），标题栏改为轻量半透明底色 + 细分隔线，Dock 改为纯主题色胶囊；消除每帧对滚动内容的 RenderEffect 模糊开销。
  - 去掉所有逐帧驱动的重绘：`LiquidGlassCard` / `glassEdge` / `GlassCapsule` / `GlassCircleIconButton` 不再读取 `GlassScrollState.velocity` 与设备倾斜（`rememberDeviceTilt` 恒为 0、不再注册加速度计），`GlassScrollTracker` 不再每帧 `withFrameNanos` 轮询写入速度；滑动时列表项不再每帧重绘。
  - 去掉 `LiquidGlassCard`、`GlassCapsule`、`GlassCircleIconButton` 的 `graphicsLayer` 离屏层，Dock 去掉随滚动速度更新的缩放/位移图层；保留卡片阴影、边缘玻璃静态叠层与按压反馈。
  - 首页「社区」筛选与其它分类一样默认折叠 5 条（点「展开全部」再渲染），避免一次组合 50~150 条社区帖导致长列表卡顿。
  - 首页权重条 / 体检得分环 / 提示浮层等硬编码浅色同步改为主题 token。
- 构建成功，38 单测全绿；versionCode 39 / versionName 1.20.0；产物 `dist/app-debug.apk`。

### 20.1 v1.20.1 恢复玻璃效果 + 修复滑动 / 切页卡顿与首帧闪动（2026-12-22）
- 保留玻璃效果（回应「不要把玻璃效果去掉」）：
  - 恢复页面内容层 Haze 源（glassContentHazeSource()）与吸顶标题栏 / 底部 Dock 的 hazeChild 实时模糊；标题栏仅在滚动真正开始后挂 blur，Dock 半透明（0.88 alpha）模糊半径统一降到 10dp，避免不必要的 RenderEffect。
  - 卡片 / 玻璃边缘恢复滑动迎光与按压玻璃叠层（LiquidGlassCard、glassEdge、Dock 读取 GlassScrollState.velocity），仍不恢复设备倾斜传感器、不给每张卡片挂 graphicsLayer 离屏层。
  - GlassScrollTracker 改为按 20Hz（48ms）汇总位移再写入速度，滚动停止立即复位；相比逐帧写入，全屏玻璃重绘频率降到约 1/3。
- 新闻列表卡顿 / 冲突（用户方向）：
  - 首页「持仓动态」在折叠态（≤5 条）仍保持统一合卡；点「展开全部」或切换社区长列表后，改为 itemsIndexed 拆成独立 LazyColumn item（轻量 FeedRowCard：SurfaceWhite + glassEdge + CardBorder，无 shadow/离屏层），不再把几十上百条 FeedRow 塞进单张超高 LiquidGlassCard 导致滑动持续整块测量 / 重绘。
- 底部导航切页首帧闪动（全局）：
  - 新增 GlassHeaderScaffold：使用 SubcomposeLayout 在同一次 measure 中先测量吸顶标题栏高度，再把精确 topInset 交给内容列表；首页与家庭资产页移除 headerHeightPx 首帧 0 + onSizeChanged 异步更新，切到资产页 / 首页时金额与首卡不再先在顶部标题栏闪一下再落回。
  - 其余页面（设置 / 体检 / AI / 性能 / 文章 / 详情）走 Scaffold 默认 contentWindowInsets 或 statusBarsPadding()，无需异步 header 高度，已核对不存在同类首帧 inset=0。
- 构建成功，38 单测全绿；versionCode 40 / versionName 1.20.1；产物 dist/app-debug.apk。

### 20.2 v1.20.2 修复滚动时标题栏下方黑线（2026-12-22）
- 现象：滑动时吸顶标题栏（例如「美股长持」筛选行）下方出现一条横贯全屏的黑线。
- 原因：v1.20.1 在 GlassScrollHeader 底部叠加的「滑动迎光带」直接用未归一化的 scrollState.velocity（px/帧，最大可达 20+）乘 alpha，且浅色主题下 primaryBlue 是墨黑 #111827，导致 alpha 被放大到接近 1 画出整条黑色横线。
- 修复：移除标题栏这条额外的速度渐变带（标题栏玻璃感仍由 Haze 实时模糊 + 磨砂底 + 0.8dp 细边框提供），卡片 / Dock 的迎光带仍使用归一化到 ±1 的 scrollVelocity / 26，不受影响。
- 构建成功，38 单测全绿；versionCode 41 / versionName 1.20.2；产物 dist/app-debug.apk。
## 19. ~~v1.29.0 账号体系落地记录（as-built，2026-12-24）~~ **已回滚，v1.30.0 恢复单用户**
> ⛔ **本记录已失效**：用户 2026-12-24 决定不做注册登录，v1.30.0 已删除 `core/auth/SessionStore.kt`、`core/network/AuthApi.kt`、`data/api/AuthDtos.kt`、`AuthRepository(+Impl)`、`feature/auth/*`、`navigation/AuthGate.kt`、`GlassPrimaryButton`，`AuthInterceptor` 回归「只加内置 Token」，`MainActivity` 回归 `PortfolioAppRoot()`，设置页移除「账号」卡。
> 当前生效的鉴权与启动链路见本文件 §16、§17（内置 `BuildConfig.API_BASE_URL` / `API_TOKEN`）。以下内容仅作历史存档。


**结构**（与 §18 的玻璃体系保持一致，没有引入新视觉语言）：

| 层 | 文件 | 说明 |
| :--- | :--- | :--- |
| 存储 | `core/auth/SessionStore.kt` | DataStore（`session`）存 `token/email/user_id/expires_at`；对外只暴露 `AuthState = Loading / SignedOut / SignedIn`。同文件里的 `SessionTokenHolder` 是给 OkHttp 用的内存副本（拦截器在后台线程，不能 `runBlocking` 读 DataStore） |
| 网络 | `core/network/AuthApi.kt`、`data/api/AuthDtos.kt` | 7 个接口 + DTO；baseUrl 仍是占位 `http://localhost/`，由 `DynamicBaseUrlInterceptor` 改写 |
| 鉴权头 | `core/network/RuntimeConfig.kt` | `AuthInterceptor`：**有会话发会话 Token，没有才回落 `BuildConfig.API_TOKEN`**（迁移期旧包兼容） |
| 仓库 | `domain/repository/AuthRepository.kt`、`data/repository/AuthRepositoryImpl.kt` | `capability/sendCode/verify/me/logout/clearLocal`；错误统一走 `ErrorMapper` |
| 闸门 | `navigation/AuthGate.kt` | `Loading` → 玻璃底占位；`SignedOut && capability.loginReady` → 登录页；其余 → `PortfolioAppRoot()`。同时订阅 `AuthEventBus`，任意 401 清本地会话（等价于回到登录页） |
| 页面 | `feature/auth/LoginScreen.kt`、`AuthViewModel.kt` | 一页两态：邮箱 → 6 格验证码；60s 重发倒计时；错误是输入框下方 11.5sp 红字 |
| 组件 | `core/ui/components/Glass.kt` 新增 `GlassPrimaryButton` | 48dp / 999dp 胶囊 / 白 97%→80% 竖向渐变 / 1dp 内描边（顶白 → 底 rimCyan）/ 禁用态白 66%；**不用纯黑**（§18 口径） |
| 设置 | `feature/settings/*` | 「账号」卡插为第一张（邮箱 + 状态 + 注册时间 + 最近登录 + 红字「退出登录」），其余四张卡不动 |

**行为决策**

1. **没配 SMTP 也不锁死 App**：启动先打 `/auth/status`，`login_ready=false` 就按旧内置凭证进主界面，设置页第一张卡显示「未登录 + 原因」。这样后端没升级、或换了服务器忘配 SMTP 时，App 仍然可打开。
2. **401 不再引导用户去设置页填 Token**（那条链路已经删掉），改为提示「登录已失效，请重新登录」并自动回登录页。
3. 会话 30 天，服务端在剩余不足 15 天时滑动续期；单账号最多 5 个会话，超出踢最旧。

**验证**：`gradlew.bat :app:testDebugUnitTest :app:assembleDebug` → BUILD SUCCESSFUL，versionCode 63 / versionName 1.29.0，产物 `dist/app-debug.apk`（13.8 MB）。真机交互链路（发码 → 收码 → 登录 → 重启仍登录 → 退出 → 再登录）尚未在设备上跑过，本机 `adb devices` 无设备。

---

## 21. v1.37.0 第 1 步：P0 算账修复 + 去后端依赖（as-built，2026-12-27）

对应 `docs/17-持仓与记账核心优化待办.md` §1 的 8 项 P0 与 §2 的 3 项 P1。**改动全在客户端，后端零改动**；`:app:testDebugUnitTest` 112 例全绿、`:app:assembleDebug` 成功，versionCode 110 / versionName 1.37.0。

### 21.1 新增「汇率组」抽象（P0-5，其余多项的地基）

| 文件 | 说明 |
| :--- | :--- |
| `core/market/FxRates.kt` | `data class FxRates(usdCny, hkdCny)`，CNY 恒为 1；`convert(amount, from, to)` 三币种换算，USD↔HKD 经 CNY 中转；缺哪条汇率就原样返回，不猜 |
| `core/market/DirectQuoteClient.kt` | 新增 `hkdCny()`（腾讯 `whHKDCNY` → Frankfurter `base=HKD` 兜底）、`fxRates()`；Frankfurter 地址改为模板 `base=%s` |
| `core/settings/SettingsStore.kt` | 新增 `LAST_FX_HKD` / `lastFxHkdCny()` / `setLastFxHkd()`，与 `LAST_FX` 同样每天只刷一次 |

口径：所有原先传 `fxUsdCny: BigDecimal` 的地方统一改传 `fx: FxRates`（LocalCalc / LedgerCalc / LocalStore / LocalReadModel / LocalSnapshots / AiPayloadBuilder / OptimisticPatcher / 4 个 Repository / HomeViewModel / HoldingDetailViewModel / DailyGuardWorker）。域模型 `Fx` 增 `hkdCny`，带默认值，DTO 与后端契约不动。

### 21.2 算账口径修正（P0-1 / P0-2 / P0-3 / P0-7 / P0-8）

- **结算范围（P0-1）**：`LocalStore.settlePortfolio(id, fx)` 内部改走 `replaySymbols(portfolioId)`，范围 = 未归档流水涉及的标的 ∪ 有期初记录的标的（排除 `__portfolio__`）。删掉某标的最后一笔未归档流水后能回滚到期初；期初为 0 时直接删掉物料化持仓行。
- **已实现盈亏联动（P0-2）**：手改 `realizedPnl` 时反算 `__portfolio__` 期初 = 新值 − 流水已实现合计（新增私有 `ledgerRealizedSum`），再结算，保证「期初 + 流水」合计等于用户填的数，下次结算不会覆盖。
- **改基准币种（P0-7）**：`updatePortfolio` 改币种时用 `FxRates` 换算 `realizedPnl` 与 `__portfolio__` 期初（`¥7000 → $1000` 而不是 `$7000`）；纯改名不动台账。
- **今日盈亏（P0-3）**：`LocalCalc.Row` 增 `prevValueDisplay / prevValueNative`；`todayPnl[].pct` 与 `summary.prevValueDisplay` 改为 ÷ 昨收市值（与后端 `prev_value_display` 一致），不再用成本或倒推；`HoldingBasic.todayContributionPct` 从恒 `null` 改为「今日盈亏 ÷ 组合昨收总市值 × 100」，持仓详情页「对组合贡献」恢复显示。
- **家庭资产月环比（P0-8）**：`LocalCalcInput` 增 `prevMonthNetWorthCny`；`familySummary` 输出 `monthDelta / monthDeltaPct / monthLabel`；`LocalReadModel.previousMonthNetWorth()` 取本机 `family_months` 中「当前月之前最近一条」（当前月按 `Asia/Shanghai`）。首月无上期快照仍为 null，不占位。

### 21.3 存储层与迁移（P0-4）

- `LocalTransactionEntity` / `LocalLedgerOpeningEntity` 补 `ForeignKey(portfolioId → local_portfolios.id, onDelete = CASCADE)` 与 `portfolioId` 索引；DAO 增 `deleteTransactionsOf / deleteOpeningsOf`；`deletePortfolio` 先显式清流水与期初再删组合（双保险）。
- Room **version 2 → 3**，新增 `MIGRATION_2_3`：建新表 → 搬数据（过滤 `portfolioId` 已不存在的孤儿行）→ drop 旧表 → rename → 建索引；`DiModules` 同时注册 `MIGRATION_1_2`（此前只在清库时生效，升级路径会崩）。
- 已在内存 SQLite 上跑通迁移：v2 建表灌数据（含孤儿流水/期初）→ 迁移后孤儿被过滤、其余字段完整；打开外键后删组合级联清空两表、写孤儿被拒；列名/类型/非空/主键顺序/索引名与 `app/schemas/.../3.json` 逐项一致。

### 21.4 记账体验（P0-6）

- `LedgerCalc` 增纯函数 `previewAt(open, txs, index, draft)`（把草稿放回原位整体重放，精确预览这笔改动后的股数/均价/已实现）与 `availableQuantity(open, txs, beforeIndex)`（只重放这笔之前）。
- `TransactionModels.LedgerBook` + `TransactionsPage.books`（`LocalStore.transactionsPage` 对每个有期初的标的组装）；`TransactionSheet` 的超仓校验改用「这笔之前可卖数量」，文案改为「这笔之前可卖 / 当前可卖 X 股，卖出数量超了，请检查」。

### 21.5 去后端依赖（P1-1 / P1-2 / P1-3）

- **标的搜索（P1-1）**：新增 `core/market/SmartBoxClient.kt` 直连 `smartbox.gtimg.cn`（GB18030 解码 + `\uXXXX` 还原，纯函数 `parse()` 便于测试），规则对齐后端 `search_service.py`：只保留 A 股 `GP-A / ETF / LOF`、美股 `GP`（去掉 `.OQ/.N` 等后缀取主干）、港股 `hk`（左补 0 到 5 位、币种 HKD），过滤指数与债券。排序 rank：代码精确 0 / 代码前缀 1 / 拼音 2 / 名称前缀 3 / 名称包含 4。
- **手填兜底（P1-1）**：`manualCandidate()` —— 显式 `CN:/US:/HK:` 前缀优先，否则 6 位数字→CN、3–5 位数字→HK、字母→US；名称显示「手填 600519」，入库时去掉前缀等行情名称覆盖。断网或冷门标的也能直接记账。
- **详情与行业（P1-2）**：`AssetRepositoryImpl.detail` 读本机 `local_assets`（无记录时直连取一次价落库），`patchSector` 写本机并标 `sectorSource = "manual"` —— 断网可改、随备份导出导入持久化、本地计算立刻能读到。**仅 `insights`（资讯）仍走服务端**。
- **去配置门禁（P1-3）**：`HomeViewModel.unconfigured` 恒 false，删除 `!s.configured` 的清空/拦截与 `primeFromLocalCache / refresh / pollOnce / onScreenShown` 里的判断；`loadFeed` 改为「未配置就静默跳过」（不弹错误，本机缓存照旧）。`HomeScreen` 删 `UnconfiguredGuide` 分支与组合函数；`FamilyAssetViewModel / Screen` 同理。

### 21.6 测试

新增 `core/market/SmartBoxClientTest`（6 例）；`LocalCalcTest` 增 5 例（今日涨跌幅分母=昨收市值、无昨收时为 null、月环比 7600 / 70.37% / `2026-12`、无上月快照为 null、港股 HKD 0.9 折算）；`LedgerCalcTest` 增 3 例（USD→HKD 经 CNY 中转、`availableQuantity`、`previewAt` 改历史卖出）。合计 112 例，0 失败。

### 21.7 遗留

- 真机 UI 手测未做；`LocalStore` 里依赖 Room 的行为（结算范围、期初反算、books 组装）目前只有编译期 + 纯函数级验证，缺仪器化测试。
- 港股 `assetType` 判定（`GP` / `ETF` / `GP-H` → 股票 / ETF / 港股）是启发式，未与后端逐项对齐。
- `docs/17` §3 / §4 的第 2、3 步（快捷记账闭环、全部组合聚合、SPLIT、收益曲线口径等）仍未开工。

## 22. v1.38.0 第 2 步：记账闭环 + 减法（as-built，2026-12-27）

全部改动在 `android/`，后端零改动。详细清单见 `docs/17-持仓与记账核心优化待办.md` §7，这里只记架构层面的新增约定。

- **记账入口不再跳页**：`HoldingDetailScreen` 直接托管 `feature/transactions/TransactionSheet`（`HoldingDetailViewModel` 注入 `LedgerRepository`，`openLedger(side)` / `saveTransaction()`），页面只保留「该标的流水 ›」作为查看入口。`Routes.transactions(pid, symbolKey, side)` 多了 `side`，从别处跳流水也能开面板。
- **`AssetRepository.search` 成为面板内搜索的唯二依赖**：`TransactionSheet` 用 `onSearch: (suspend (String) -> List<AssetOption>)?` 回调 + 300ms 防抖，不在 UI 层直连任何网络；ViewModel 侧统一 `assetRepository.search(q, limit = 8)`。
- **「全部组合」是虚拟只读视角**：`LocalCalc.ALL_PORTFOLIO_ID = "__all__"`，`summary(input, id)` 内部转 `summaryAll()` 并按 `symbolKey` 合并重复持仓；聚合行 `HoldingBasic.id = null`（照 §14-invariant 8 的「全部资产」口径），因此点击只能进标的详情。`PortfolioRepositoryImpl.syncScopeId()` 把 `__all__` 映射成「所有持仓取价」，且不走服务端兜底。
- **选中态不落盘**：`HomeUiState.allSelected` 只在进程内有效，设置里只存真实组合 id；切「全部组合」不写 DataStore，避免删组合后残留指向虚拟 id。
- **Tab 容器改成 route 驱动**：`AppNavHost` 的 Tab 保活从「按下标」改为「按 route」（`visitedTabs: SnapshotStateMap<String, Boolean>`），这样「极简记账模式」动态增减 AI Tab 时不会错位、也不丢已加载页面；正停在被隐藏的 Tab 上会自动回到「组合」。
- **极简记账模式的数据含义**：只是一个展示与请求开关（`AppSettings.minimalMode`），不改任何计算口径；关掉 AI Tab 时首页的 AI 体检入口卡一起隐藏，避免死入口。

## 23. v1.39.0 第 3 步 + 批次导入（as-built，2026-12-27）

`docs/17` 第 3 步（进阶统计与资产细节）与 P2 余项（CSV / 券商文本导入）落地，后端零改动，133 个 JVM 用例全绿。

**新文件**
- `data/local/portfolio/MaturityCalc.kt`：固收到期口径纯函数（`category = fixed` + 有到期日，剩余天数 ≤7 天或已过期命中，按剩余天数升序）。
- `data/backup/MaturityNotifier.kt`：本地通知（渠道「固收到期提醒」，最多列 4 条，点通知进 `MainActivity`；Android 13+ 未授权静默跳过）。
- `data/local/portfolio/ImportParser.kt`：券商文本 / CSV 解析纯函数（持仓 / 流水双形态、自动识别分隔符与表头、代码与日期归一化、重复持仓加权合并）。
- `feature/importflow/ImportViewModel.kt` + `ImportScreen.kt`：粘贴或 SAF 选 CSV → 预检 → 写入本机库；路由 `Routes.IMPORT`，入口在流水页筛选行右上「批量导入 ›」。

**口径决策（改代码前先看这几条）**
- **`SPLIT` 复用 `quantity` 列存比例**（1 拆 2 填 2、2 合 1 填 0.5）：不新增列、不做 Room 迁移、不动备份 Schema v1；`replay` 里 `q *= ratio`、`c /= ratio`，已实现与现金流都不变，所以拆股不会污染区间统计与收益曲线。
- **收益曲线的收益额与收益率统一由 `LedgerCalc.adjustedCurve` 产出**：`累计投入本金 = 起点市值 − Σ(起点之后现金流)`、`累计收益 = 市值 − 本金`。以后任何「加仓/取钱」相关口径改动都要先改这个纯函数和它的 4 个单测，别在 Repository 里另算一套。
- **流水统计只统计未归档流水**：被「改持仓 / 删持仓」折进期初的流水不再计入本月/今年/全部统计，界面上用 `archivedCount` 明确提示「另有 N 笔已并入期初」。
- **到期转入现金是「改类目」不是「新增一条」**：`rollIntoCash` 把该条改成现金类目、金额 = 本金 + 到期利息、备注写清本金与利息，净资产不变、条目保留，可再编辑改回固收（不产生重复条目、不需要回滚逻辑）。
- **贵金属三向联动写在 `onValueChange` 里**（`syncMetal`），不用 `LaunchedEffect` 反向推导：避免「程序改金额 → 触发重新计算 → 又改回单价」的抖动。


## 24. v1.40.0 复核反馈闭环（as-built）

**范围**：`docs/17` §9 —— 用户逐行复核后列出的 7 处 bug / 漏接线 + 5 条增强里挑的 2 条。后端零改动，全部落在 `android/`。

**新增 / 改动文件**
- `domain/model/Models.kt`：`FamilyAssetItem.matureInterestNative`（原币种到期利息，与折人民币的 `matureInterest` 并存）。
- `data/local/portfolio/LocalCalc.kt`：`familySummary` 同步用 `raw.amount` 算 `matureInterestNative`。
- `feature/familyasset/FamilyAssetViewModel.kt` / `FamilyAssetComponents.kt`：`rollIntoCash` 与到期确认弹窗改用原币种利息。
- `feature/home/HomeScreen.kt`：`PerformanceEntryRow`（收益走势入口）+ 「按市值排序」改 `marketValueDisplay`。
- `feature/performance/PerformanceScreen.kt` / `data/local/portfolio/LocalSnapshots.kt`：档位改周/月/季/年（`week/7 · month/30 · quarter/90 · year/365`）。
- `data/local/portfolio/MaturityCalc.kt` / `data/backup/DailyGuardWorker.kt`：`notifyDue`（7/3/1/0/-1 天推通知）。
- `feature/importflow/ImportViewModel.kt`：注入 `SettingsStore`、`latestFx()` 取代 `FxRates.NONE`、流水按 `tradeDate + line` 升序写。
- `data/local/portfolio/ImportParser.kt`：`SymbolMode`（`STRICT` / `HK_MIN4` / `LENIENT`）+ 港股与 `CN:`/`US:`/`SH:`/`SZ:` 前缀归一化；流水解析先 STRICT 再 HK_MIN4。
- `data/local/portfolio/LocalStore.kt`：`addTransaction` 增 `assetName`/`assetType`/`assetPrice`，内部 `mergeAssetMeta` 只补空字段。
- `feature/transactions/TransactionSheet.kt` / `TransactionsViewModel.kt` / `TransactionsScreen.kt`、`feature/holdingdetail/*`：新标的元数据透传、改日期后按插入位置预检、CSV 导出入口。
- `data/local/portfolio/LedgerCalc.kt`：`previewInsert`（插入式预览）。
- `data/local/portfolio/StatementCsv.kt`（新）：CSV 对账单生成纯函数。

**口径决策**
- **固收利息必须带币种**：`matureInterest` 只用于展示汇总（折人民币），任何「写回金额」的地方一律用 `matureInterestNative`，否则跨币种会凭空放大利息。
- **代码归一化分三档宽松度**：流水里的数字既可能是数量也可能是港股代码，所以 `STRICT`（只认强特征）→ `HK_MIN4`（裸数字 4–5 位）→ `LENIENT`（3 位也认，仅持仓表首列与手填入口）。以后再加市场，往 `SymbolMode` 里加分支，不要在调用点写特例。
- **改日期 = 换位置**：编辑历史流水的日期变了，就当成「删掉旧的、在新位置插一条」，用 `previewInsert` 预览；`previewAt` 是替换语义，不能混用。
- **CSV 对账单与备份文件分工**：`.json` / `.pfbackup` 是机器格式（重装恢复），`StatementCsv` 是给人看的平表（Excel 复盘/算税），两者互不复用、互不替代。