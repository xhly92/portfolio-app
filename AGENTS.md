# AGENTS.md — 给 AI 协作者的入口

本仓库是「跨市场投资组合管理 App（A 股 + 美股）」的代码仓。**先读本文件，再按 §5 的索引去读对应文档。**
**工程统一位于 `D:\Project\Test1`（2026-12-21 从 C 盘迁移，此后所有代码/构建只写 D 盘，禁止再改 C 盘代码）。** 当前后端 v2.8.0（`backend/`，Python FastAPI，166 个 pytest 通过；已部署 GCP `/opt/portfolio/portfolio-app`，**已开 `ENABLE_PERSONAL_API=0`：服务端零个人数据，只做行情/资讯/翻译/AI 网关**；v2.4.0 落地 AI 诊断：`ai_reports` 表 + `GET/POST /api/v1/ai-diagnosis`，默认智谱免费模型 `glm-4.5-flash`，Key 仅放服务端 `.env`；社区讨论源：美股 **雪球（中文美股讨论，主源）** + [StockTwits（散户情绪，`CONTENT_STOCKTWITS_ENABLED=1` 才装）] + Hacker News + 东方财富美股吧，A 股东方财富股吧；Reddit 已弃用（官方 403/429、PullPush 废弃、Arctic Shift 归档滞后约 6 天），动态流单只标的可返回 60 条社区帖）；Android 客户端 v1.40.0（`android/`，Kotlin 2.0 + Compose + Hilt + Retrofit + Room，versionCode 113，已支持深色模式；v1.33.0 落地个人数据本地化阶段 3–5：Room `portfolio_user.db` 八张 `local_*` 表、`data/backup`（Schema v1 + AES-GCM 加密备份 + 覆盖/合并导入）、设置页「数据与备份」卡、`LocalCalc` 本地计算引擎（首页/资产页数字由本地库计算）、`DirectQuoteClient` 手机直连腾讯行情/汇率；v1.37.0 完成 `docs/17` 第 1 步：`FxRates` 三币种汇率（含 HKD）、结算范围/已实现盈亏联动/今日盈亏昨收分母/月环比等 8 项 P0 修完，流水与期初补 CASCADE 外键并完成 Room v2→v3 迁移，标的搜索改直连腾讯 SmartBox + 手填兜底、详情与行业读写本机、首页与资产页去掉服务端配置门禁；v1.38.0 完成 `docs/17` 第 2 步：持仓详情三胶囊直达买/卖/分红面板、面板日期点选 + 一键最新价 + 「清仓」快捷填、已清仓标的归档与补记（流水页折叠区 + 面板搜新标的）、「全部组合」聚合视角（重复持仓合并、已实现折算相加、只读）、「极简记账模式」开关（隐藏动态/洞察/AI Tab）），v1.39.0 完成 `docs/17` 第 3 步与 P2 余项：流水「本月/今年/全部」区间统计（已实现/分红/费用/净现金流）+ `SPLIT` 拆股（复用 `quantity` 存比例，不迁移表结构）、收益曲线改券商口径 `累计收益 ÷ 累计投入本金`（剔除加减仓资金进出）、贵金属克重/单价/总额三向联动、固收到期 7 天本地通知 + 「转入现金」一键改类目、CSV/券商文本批量导入（`ImportParser` 纯函数 + 预检后写本地库）；v1.40.0 闭环 `docs/17` §9（用户逐行复核反馈）：修 7 处真实 bug——美元/港币固收「转入现金」跨币种混加利息（改原币种 `matureInterestNative`）、收益走势页首页入口未接线、首页「按市值排序」改用 `marketValueDisplay`、批量导入改用本机最新汇率 + 按日期排序 + 港股/前缀代码归一化（`SymbolMode` 防数量列误判）、记一笔新标的落名称/类型/参考价、编辑历史流水改日期后按插入位置预检（`LedgerCalc.previewInsert`）、收益走势档位改周/月/季/年 + 到期通知只在 7/3/1/0/-1 天推；另加 CSV 对账单导出（`StatementCsv` + SAF 另存）与「成交总额 ↔ 单价」双向联动。v1.41.0 补全基本记账功能（`docs/17` §10）：防手滑校验（未来成交日拦截 + 疑似重复确认 + 导入去重默认跳过）、删除流水 Snackbar 撤销（原 id 原样插回，期初变动则拒绝）、记一笔「沿用上一笔」快捷填充；费用拆佣金/税费与组合内现金联动明确不做。v1.42.0 新增**日常收支记账一期**（`docs/17` §11，后端零改动、纯本机）：底部导航在「资产」右侧新增「收支」Tab（5 Tab：组合/资产/收支/AI 诊断/设置），Room v3→v4 加 `local_cash_tx` 表，`CashbookCalc` 纯函数算月度汇总/分类排行/环比/按日分组/疑似重复，`CashbookCsv` 导出月报；每笔收支可选联动「家庭资产 → 现金」条目余额（默认开，设置「收支联动现金」可改），删除可撤销；资产页净资产下方加「本月收支」入口卡。v1.42.1 补「记一笔记住上次的现金条目」（`CashbookCalc.pickCashItemId`：编辑优先 > 上次用过 > 第一条，记忆落 DataStore `cashbook_last_cash_id`）。v1.43.0 收支分类改 5 列图标网格（`docs/17` §11.7）：支出 8→15 类（5×3 一屏）、收入 4→8 类（5×2，旧收入「其他」经 `CashbookCalc.canonicalCategory` 折算为「其他收入」，老数据不迁移），新增 `CashCategoryIcons` 23 个线稿图标，`CashTxSheet` 分类区改圆形图标网格（选中实心圆走 `ChipDark/OnChipDark`）、明细行左侧改用分类图标、记账成功 Snackbar 带「再记一笔」动作（`reopenTick` 重开空面板）。不做预算提醒、多账户/信用卡账单、报销应收应付、支付宝/微信账单导入、周期记账、图表分析中心、自定义分类。本机 Windows 编译通过、162 个 JVM 单测全绿，产物 `dist/app-debug.apk`。v1.46.0 新增**改动即备份**：改动即备份**常开、设置页不设开关**（只要配置了本机目录或 WebDAV 目标就生效，独立于每日开关）；新增 `AutoBackupScheduler`——`LocalStore.touchModified()`（每笔用户写操作落库后）、导入恢复完成、App 启动兜底都会触发，**无定时等待**：只置 pending 标记并确保一轮后台循环在跑，最后一笔改动落库后立刻备份一次，备份期间又有新改动就再补一轮直到清空（`AutoBackupManager.runAutoBackupForChange` 只看该开关不看每日开关）；自动备份文件名精确到秒（`yyyyMMdd-HHmmss`）避免一分钟多份重名，滚动保留数 10→30（手动备份仍绝不动）；失败不重试，靠下一次改动或每日 `DailyGuardWorker` 兜底。

## 1. 30 秒了解

- **做什么**：给个人投资者管理 A 股 + 美股多个组合；按汇率折算总资产；确定性计算健康分与红灯/黄灯预警；每日快照。
- **不做什么（用户已明确拍板，别自作主张加回来）**：单只债券模型、把今日盈亏跨市场合并成一个数；AI 诊断（`ai_reports` 表 + `/api/v1/ai-diagnosis`）已于 v2.4.0 按 `docs/11` 落地，但**不做** SSE 流式、不做 BYOK、不做多轮对话。
- **技术栈**：Python 3.12 / FastAPI / SQLAlchemy 2.0 async / SQLite（本地默认）或 PostgreSQL 16（生产）/ Redis（可选，默认进程内 TTL 缓存）/ APScheduler（进程内）/ httpx / pytest。
- **外部数据源（只有后端能访问）**：腾讯行情 `qt.gtimg.cn`（A 股 + 美股批量报价，唯一主源）、腾讯 SmartBox `smartbox.gtimg.cn`（搜索联想）、Frankfurter `api.frankfurter.dev`（USD/CNY 日频汇率 + 历史区间汇率）、东方财富 `push2his/push2.eastmoney.com`（收益走势用日 K/分时历史）、东方财富公告/研报/分红/个股新闻搜索（A 股资讯）、Finnhub（可选，美股兜底 + 美股新闻/评级/财报日，需 `FINNHUB_API_KEY`）、Yahoo Finance RSS/Chart（美股新闻 + 分红兜底）、Seeking Alpha Breaking News RSS（免费快讯；`/article/` 分析文章可能有付费墙，已全站过滤）。
- **状态**：后端 v2.7.0，143 个 pytest 全绿，真实行情端到端跑通；社区源弃用 Reddit（三条免 OAuth 路全废、Arctic Shift 归档滞后 6 天），美股改为 **Bluesky**（`api.bsky.app/xrpc/app.bsky.feed.searchPosts`，免 key、机房 IP 可直连、秒级新帖）+ 雪球 `/query/v1/symbol/search/status`（匿名 cookie、中文、单标的 20 条、900s 缓存）+ StockTwits `symbol/{sym}.json`（`cursor.max` 翻页、Bullish/Bearish 聚合情绪，Cloudflare 拦截故默认关闭，`CONTENT_STOCKTWITS_ENABLED` 可开）；Finnhub `news-sentiment`/`social-sentiment` 属付费档（403），情绪从讨论流标签自算；**GCP 香港服务器实测**：StockTwits 被 Cloudflare 拦、雪球回 `Seek IP Blacklisted`（拉黑机房 IP），服务器侧社区 = 东财股吧（3 页）+ Hacker News，雪球只在国内出口有效（失败后 600s 冷却）；AI 诊断默认智谱免费模型 `glm-4.5-flash`（Prompt `ai-diag-v4` 七维体检（总资产口径含现金/其他资产/负债，不向用户索要输入），默认不限次数 `AI_DAILY_LIMIT=0`）（服务端 `.env` 的 `LLM_API_KEY`，未配置则 App 显示「AI 诊断未开启」）。`docs/openapi.json` 为最新契约。
- **Android 端状态**：v1.0.0 代码完成（42 个 Kotlin 主源文件 ≈5800 行 + 3 个测试类），`:app:assembleDebug` 成功、`:app:testDebugUnitTest` 26/26 通过；包名 `com.pfapp.portfolio`，应用名「我的组合」，minSdk 26 / compileSdk & targetSdk 35 / jvmTarget 17；尚未做真机 UI 手测。

## 2. 常用命令（都在 `backend/` 下执行）

```bash
pip install -r requirements.txt                                  # 依赖
pytest -q                                                        # 143 个测试，不触网（假 provider / 假 LLM），约 18s
uvicorn app.main:app --port 8000                                 # 起服务；默认 SQLite：backend/data/portfolio.db
API_TOKEN=demo-token uvicorn app.main:app --port 8000            # 本地演示用 token
python scripts/demo_flow.py --base-url http://127.0.0.1:8000 --token demo-token   # 真实行情端到端（幂等）
curl -s http://127.0.0.1:8000/openapi.json -o ../docs/openapi.json               # 改了接口后重导契约
```

- 停止本地服务：`for p in $(pgrep -f "[u]vicorn app.main"); do kill $p; done`（不要用 `pkill -f "uvicorn app.main:app"`，会把当前 shell 也杀掉）。
- 环境里可能没有 venv：创建 `python3 -m venv .venv && source .venv/bin/activate`。
- `docker compose up -d --build` 用于生产（Postgres + Redis），但本开发环境没有 Docker，未实测。

## 2.1 Android 常用命令（都在 `android/` 下执行）

> 完整环境说明、排障与交付规范见 `docs/10-编译打包与环境指南.md`；新会话可加载用户 Skill `portfolio-apk-build`（`C:\Users\xhly9\DoubaoWork\skills\portfolio-apk-build\SKILL.md`）。

**本机（Windows，用户电脑）构建**：默认 PATH 上的 java 是 JDK 1.8 不可用，必须先设 `JAVA_HOME` 指向 Android Studio 自带 JBR；Android SDK 在 `C:\Users\xhly9\AppData\Local\Android\Sdk`（已装 android-35 + build-tools 35.0.0），`local.properties` 只在构建机存在（gitignore）。

```powershell
$env:JAVA_HOME='D:\Software\Android Studio\jbr'
cd D:\Project\Test1\android
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug --console=plain   # JVM 单测 + debug APK（app/build/outputs/apk/debug/app-debug.apk）
Copy-Item -LiteralPath 'D:\Project\Test1\android\app\build\outputs\apk\debug\app-debug.apk' -Destination 'D:\Project\Test1\dist\app-debug.apk' -Force
```

**任意机器（Linux/macOS/Windows）**：装 JDK 17+ 与 Android SDK（`platforms;android-35`、`build-tools;35.0.0`），写 `android/local.properties` 的 `sdk.dir=...`，然后 `./gradlew :app:assembleDebug` 或 `gradlew.bat :app:assembleDebug`；或用 Android Studio（Ladybug 2024.2+）直接 Open `android/` 目录。

- 真机安装：`adb install -r dist/app-debug.apk` **装好即用**（v1.28.0 起服务器地址与访问凭证已内置，设置页只留「测试连接」自检）。内置值在构建时注入 `BuildConfig`：`API_BASE_URL` 默认 `http://34.92.172.102:8000/`，可在 `android/local.properties` 用 `pf.apiBaseUrl` 覆盖（调试本机后端）；Token 取同文件的 `pf.apiToken`（或环境变量 `PF_API_TOKEN`，**不入库**）。
- 改 Android 代码前**必读** `docs/07-Android端架构设计.md`（重点 §14 十条不变量 与 §16 实现落地记录）。
- **真机联调（不依赖电脑局域网）**：后端跑起来后执行 `backend/scripts/public_tunnel.sh start` 拿公网 HTTPS 地址（手机 4G/5G 直连）；详见 `docs/07-Android端架构设计.md` §12.1（还列了 `adb reverse` 与公网服务器部署两种方式）。

## 3. 不可破坏的不变量（改代码前必读）

1. **精度**：金额/价格/股数/汇率/权重一律 `Decimal` + 库内 `NUMERIC(18,6)`，禁止 float；JSON 输出是**字符串**。
2. **今日盈亏按市场分开**：`today_pnl[]` 里 CN→CNY、US→USD，永不相加；`amount_display` 只是展示折算。
3. **`symbol_key`** 全局唯一：`CN:600519` / `US:NVDA` / `US:BRK.B`（大写，前缀只有 CN/US）。映射到腾讯代码：`sh/sz + 代码`、`"us" + 大写代码`；**腾讯对美股代码大小写敏感**（`usNVDA` 可以，`usnvda` 不行），已有回归测试锁住。
4. **外部行情只在服务端拉**，客户端严禁直连；行情源通过 `QuoteProvider` 协议可替换，按列表顺序降级。
5. **轮询只刷「有持仓 + 该市场处于交易时段」的标的**；休市 0 外部请求。轮询 60s、缓存 TTL 75s、快照 05:35、汇率 06:05（均北京时间）。
6. **体检规则常量在 `app/services/scoring.py::ScoringConfig`**，改阈值/扣分必须同步改 `tests/test_scoring.py`、`tests/test_compute.py` 与 `docs/03-功能说明.md` §F-11。「其他/未分类、宽基指数、债券」不参与行业集中度（R3）。
7. **鉴权 = 单用户 Token**（`Authorization: Bearer <API_TOKEN>`，或 `X-API-Token`）；服务端不接受客户端传 `user_id`；所有查询按 `user_id` 过滤。
8. **计算与 IO 分离**：数学逻辑写成纯函数（`compute_summary`、`merge_views_by_symbol`、`evaluate`、`parse_tencent_response`、`parse_smartbox_response`），新逻辑同样处理；`create_app()` 支持注入假 provider，测试不触网。
9. **时间戳**：库内和输出统一 UTC；SQLite 读回 naive，用 `portfolio_service.as_utc()` 修正；写入前 `.astimezone(timezone.utc)`。
10. **契约变更流程**：改 `schemas.py` → `pytest` → 重导 `docs/openapi.json` → 更新 `docs/03-功能说明.md` 与 `docs/05-接口契约.md` → 在 `docs/06-决策与限制.md` 变更日志记一行。

## 4. 目录速览

```
portfolio-app/
├── AGENTS.md                     ← 本文件（AI 入口）
├── README.md                     ← 人类快速上手
├── dist/app-debug.apk            ← 已构建的 Android debug APK（v1.0.0，约 12.9 MB，本地自用）
├── android/                      ← Android 客户端（Kotlin 2.0 + Compose + Hilt + Retrofit + Room）
│   ├── app/src/main/java/com/pfapp/portfolio/   core / domain / data / feature / navigation（详见 docs/07 §4）
│   ├── app/src/test/             ← MoneyFormatterTest / DtoMapperTest / ErrorMapperTest + sample_overview.json（26 用例）
│   ├── gradlew / gradlew.bat / gradle/wrapper/   ← Gradle 8.9 wrapper（已生成；local.properties 机器专属、不入库）
│   └── app/build.gradle.kts / gradle/libs.versions.toml
├── docs/
│   ├── 01-项目说明.md             ← 定位、范围、技术栈、数据源、口径速览、术语
│   ├── 02-架构设计.md             ← 分层、数据流、适配层字段表、调度、缓存、部署、扩展指南
│   ├── 03-功能说明.md             ← F-01 ~ F-17 每个功能的规则/公式/字段/边界 + 页面映射
│   ├── 04-数据模型.md             ← 6 张表结构、枚举、PG DDL、时间与数值约定
│   ├── 05-接口契约.md             ← 18 个接口逐条说明、curl 示例、Android 对接清单
│   ├── 06-决策与限制.md           ← ADR、踩坑记录、已知限制、冒烟清单、V1.1 待办、变更日志
│   ├── 07-Android端架构设计.md   ← Android 客户端方案稿：技术选型、包结构、页面、数据层、金额规则、构建路径
│   ├── openapi.json               ← 机器可读契约（字段类型以它为准）
│   └── sample-overview.json       ← 真实行情 overview 响应样例
└── backend/
    ├── app/
    │   ├── main.py                ← create_app() + lifespan（建表→种子用户→缓存→http→providers→scheduler）
    │   ├── config.py              ← Settings（.env / 环境变量）
    │   ├── db.py / models.py / schemas.py / deps.py / cache.py / container.py / api_helpers.py / timeutil.py
    │   ├── scheduler.py           ← tick_market_refresh(60s) / refresh_fx_job(06:05) / snapshot_job(05:35)
    │   ├── routers/               ← portfolios.py / holdings.py / assets.py / market.py
    │   └── services/
    │       ├── providers/         ← base.py(Quote/协议) tencent.py finnhub.py fx_frankfurter.py
    │       ├── market_service.py  ← 缓存优先报价、降级链、_persist_quotes、remember_assets、get_fx_usd_cny
    │       ├── search_service.py  ← parse_smartbox_response + 本地合并排序
    │       ├── scoring.py         ← ScoringConfig / WeightItem / evaluate（纯函数）
    │       ├── portfolio_service.py ← compute_summary(纯函数) / build_summary / build_overview / take_snapshot
    │       └── sector.py          ← classify_sector / guess_asset_type（启发式映射表）
    ├── tests/                     ← conftest(假源) + test_tencent_parse / test_smartbox_parse / test_scoring /
    │                                 test_compute / test_api / test_scheduler / test_ai_diagnosis（共 114 个）
    │   ├── services/ai_service.py    ← AI 诊断：脱敏摘要 / 结构哈希 / 报告解析 / 缓存额度编排
    │   ├── services/providers/llm.py ← OpenAI 兼容 LLM 客户端（默认智谱 glm-4.5-flash）
    │   ├── routers/ai_diagnosis.py   ← GET/POST /api/v1/ai-diagnosis
    ├── scripts/demo_flow.py       ← 真实行情演示脚本
    ├── requirements.txt / .env.example / Dockerfile / docker-compose.yml / pytest.ini
    └── data/                      ← 本地 SQLite（gitignore）
```

## 5. 按任务找文档

| 你要做的事 | 先读 |
| :--- | :--- |
| 第一次接触项目 / 想知道范围与边界 | `docs/01-项目说明.md` |
| 改后端代码 / 加模块 / 换数据源 | `docs/02-架构设计.md`（§4 数据流、§5 适配层、§10 扩展指南） |
| 实现/验收某个功能、写 Android 页面 | `docs/03-功能说明.md`（含字段字典与页面↔接口对照） |
| 改表 / 写查询 | `docs/04-数据模型.md` |
| 联调 / 写客户端网络层 | `docs/05-接口契约.md` + `docs/openapi.json` + `docs/sample-overview.json` |
| 写/改 Android 代码 | `docs/07-Android端架构设计.md`（先读 §2 技术选型、§4 as-built 文件清单、§7 数据层、§8 金额规则、§14 十条不变量、§16 实现落地记录）；源码在 `android/` |
| 编译 APK / 配构建环境 / 交付安装包 | `docs/10-编译打包与环境指南.md`（或加载 Skill `portfolio-apk-build`） |
| 想知道「为什么是这样」/ 踩过什么坑 | `docs/06-决策与限制.md`（§1 ADR、§2 踩坑、§3 限制、§5 V1.1） |
| 要上生产 | `docs/06-决策与限制.md` §4 冒烟清单 |
| 换后端服务器 / 换地址、Token、搬数据 | `docs/12-换服务器与配置迁移指南.md`（§8 的 SMTP 部分属已搁置的账号体系，仅存档） |
| 家庭净资产时间轴 / 日采样 / 补录历史月份 | `docs/14-家庭净资产时间轴方案.md`（每天 06:00 日采样、真实时间轴折线、月度分类贡献、补录与删点） |
| 个人数据本地化 / 备份导出恢复 / 无状态网关 | `docs/15-个人数据本地化与导入导出方案.md`（阶段 1–4 已落地，§8 是实施记录；备份 Schema v1、checksum 算法、覆盖/合并导入、/backup/export 与 4 个无状态接口） |
| 对外发包 / 公开发布 / 上架应用商店前检查 | `docs/16-应用发布待办清单.md`（P0 发布阻断项、P1 产品功能缺口、P2 工程卫生及路线 A/B 验收清单） |
| 持仓 / 交易流水 / 记账核心优化与去后端化 | `docs/17-持仓与记账核心优化待办.md`（P0 算账与联动 Bug、P1 彻底去后端依赖与记账闭环补全、P2 极简模式与批量导入） |
| ~~登录、多用户、把现有数据迁到新账号~~ **已搁置** | `docs/13-账号体系与注册登录方案.md`（**不做注册登录**，v1.29.0 曾在 v1.30.0 全部回滚；当前仍为单一内置 `API_TOKEN` 单用户） |

## 6. 当前下一步

- **Android 端已落地并可编译**：源码在 `android/`（单模块 `:app`，包名 `com.pfapp.portfolio`），最近一次验证 `:app:testDebugUnitTest` 133/133 通过、`:app:assembleDebug` 成功（2026-12-27，v1.39.0 / versionCode 112，用户本机 Windows）。实现细节与设计稿的偏差见 `docs/07-Android端架构设计.md` §16，v1.37.0 的算账修复见 §21，v1.38.0 第 2 步见 §22，v1.39.0 第 3 步与批量导入见 §23；已知待办见 §16.4（真机手测、MockWebServer/ViewModel 单测、App 图标、R8；深色模式已于 v1.20.0 适配）。
- **`docs/17` 进度**：第 1 步（8 项 P0 + 3 项 P1）、第 2 步（快捷记一笔闭环、已清仓归档与补记、全部组合聚合、极简记账模式）、第 3 步（流水本月/今年/全部统计、`SPLIT` 公司行动、收益曲线剔除加减仓失真、贵金属三向联动 + 固收 7 天到期提醒与「转入现金」）与 P2 余项（CSV / 券商持仓文本批量导入）**全部完成**（记录见 §6、§7、§8）；§9 复核闭环（7 bug + 2 增强）、§10 基本功能补全（防手滑 / 删除撤销 / 沿用上一笔，v1.41.0 / 147 单测）与 §11 日常收支记账一期（收支 Tab + 月报 + 联动现金，v1.42.0 / 159 单测；v1.42.1 补记住上次现金条目 / 160 单测；v1.43.0 分类改 15+8 图标网格 / 162 单测）亦已落地；后续只剩真机手测与 `docs/16` 的发布待办。
- **云主机（vm）没有 Android SDK / JDK 17，仍然不能编译 Android**；源码修改只能在有 SDK 的机器上验证，改完记得同步回本仓库 `android/`（排除 `build/`、`.gradle/`、`.kotlin/`、`.idea/`、`local.properties`）。
- 后端 V1.1 待办优先级见 `docs/06-决策与限制.md` §5。

