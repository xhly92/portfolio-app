# 跨市场投资组合管理 App（A股 + 美股）— 后端 V1.0

> 状态（2026-12-22）：后端 v2.3.0（100 个 pytest 全绿，已部署 GCP；持仓动态「社区」栏目扩充：美股 Reddit 改走 Arctic Shift 归档接口（7 个子版最新帖本地按代码过滤，解决线上看不到 Reddit 的问题）+ Hacker News + 东方财富美股吧，A 股东方财富股吧抓 2 页；动态流社区上限 120 条、单标的 60 条，`limit` 上限放宽到 200）；Android 客户端 v1.17.0（versionCode 24，本机 Windows 编译通过，38 个 JVM 单测全绿，debug APK 在 `dist/app-debug.apk`，源码在 `android/`；持仓动态一次拉 150 条，「社区」筛选直接全量展示 50+ 条不折叠，其他筛选保持首屏 5 条折叠；首页总资产卡片已隐藏「收益走势（日/周/月/年）」提示且点击不再跳转；整体视觉按设计稿改为深海军蓝 + 蓝色辉光描边卡片，持仓合并为一张卡片、资产构成改为环形图；收益走势页仍保留、资产饼图与全局深色模式均已包含），尚未做真机手测。
> 本目录是独立工程，不影响你原来的方案文档。

## 0. 文档导航

给 AI 协作者的入口是根目录 [`AGENTS.md`](AGENTS.md)；完整文档在 `docs/`：

| 文档 | 内容 |
| :--- | :--- |
| [`docs/01-项目说明.md`](docs/01-项目说明.md) | 定位、V1.0 范围与边界、技术栈、数据源实测结论、核心口径速览、术语表 |
| [`docs/02-架构设计.md`](docs/02-架构设计.md) | 总体架构、模块职责、生命周期、5 条核心数据流、行情适配层字段表、调度、缓存、部署、扩展指南 |
| [`docs/03-功能说明.md`](docs/03-功能说明.md) | F-01 ~ F-17 每个功能的规则、公式、字段字典、边界与错误；末尾附「页面 ↔ 功能 ↔ 接口」对照 |
| [`docs/04-数据模型.md`](docs/04-数据模型.md) | 6 张表的字段/约束/索引、枚举取值、PostgreSQL DDL、`symbol_key` 规范、时间与数值约定 |
| [`docs/05-接口契约.md`](docs/05-接口契约.md) | 通用约定、18 个接口逐条说明、curl 示例、Android 端对接清单 |
| [`docs/06-决策与限制.md`](docs/06-决策与限制.md) | 15 条 ADR 决策记录、17 条踩坑记录、已知限制、上线冒烟清单、V1.1 待办、变更日志 |
| [`docs/07-Android端架构设计.md`](docs/07-Android端架构设计.md) | Android 客户端架构设计 + as-built 记录：技术选型与版本、as-built 文件清单（§4）、页面与路由、状态管理、数据层、金额展示规则、视觉 token、测试结果（§11）、构建验证（§12）、与设计稿偏差（§16） |
| [`docs/openapi.json`](docs/openapi.json) | OpenAPI 3.1 机器可读契约（字段类型最终依据） |
| [`docs/sample-overview.json`](docs/sample-overview.json) | 真实行情跑出的 overview 完整响应样例 |

下面 §1~§10 是快速上手版，细节以 `docs/` 为准。

## 1. V1.0 已完成的范围

| 模块 | 说明 |
| :--- | :--- |
| 多组合管理 | 创建 / 改名 / 改基准币种 / 删除；列表带每个组合的简要汇总 |
| 全部资产聚合 | `GET /portfolios/overview`：所有组合合并同一标的、计算总资产与健康分（对应设计稿「全部资产」Tab） |
| 标的搜索 | 代码 / 中文名 / 拼音首字母（如 `NVDA`、`茅台`、`gzmt`），返回最新价与涨跌幅 |
| 持仓管理 | 增 / 改 / 删；同一标的重复添加按**加权平均成本**自动合并 |
| 多币种折算 | 全链路 `Decimal`，展示币种可选 CNY / USD，权重与展示币种无关 |
| 今日盈亏 | **按市场分开**：A 股给 CNY、美股给 USD，各自附一个折算到展示币种的 `amount_display`，不跨市场相加 |
| 量化体检 | 健康分（0-100）+ 4 条规则预警（见 §5），确定性计算、可单测 |
| 分布统计 | 按资产类型 / 市场 / 币种 / 行业 四组占比 |
| 每日快照 | 每日 05:35（北京时间）写 CNY、USD 双计价快照；可查历史曲线，也可手动补一条 |
| 行情刷新 | 盘中每 60 秒只轮询「有持仓且处于交易时段」的市场；休市 0 外部请求；支持下拉强制刷新 |
| 鉴权 | 单用户设备 Token：`Authorization: Bearer <API_TOKEN>` |

**按你的决定砍掉的**：单只债券模型（不做）、AI 诊断报告（不做，`ai_reports` 表也未建）。

## 2. 与原方案文档的差异（实测后调整）

| 项 | 原方案 | 实际落地 | 原因 |
| :--- | :--- | :--- | :--- |
| 行情主源 | 腾讯(A股) + Finnhub(美股) + yfinance 兜底 | **腾讯单接口批量同时覆盖 A 股与美股**作为主源；Finnhub 仅作可选兜底（需 Key）；yfinance 未接入 | 实测 `qt.gtimg.cn` 一次请求可同时取 `sh600519,usNVDA,usQQQ`，含昨收、涨跌幅、币种、行情时间；Finnhub 免费版只能单只查询（60 次/分钟）扛不住批量；yfinance 依赖的 Yahoo 接口在本机不可达 |
| 标的目录 / 搜索 | AKShare 每日全量同步 | **腾讯 SmartBox 实时联想 + 本地 assets 缓存** | 东方财富系接口在本机 502，AKShare 主要依赖它；SmartBox 实测直接返回 代码/中文名/拼音首字母/类型 |
| 行业分类 | AKShare 行业字段 | 内置常见标的映射 + 名称关键词启发式；`PATCH /assets/{symbol_key}` 可手动修正 | 免费行情接口不返回行业；启发式结果写库后人工可改 |
| 汇率 | Frankfurter | Frankfurter（**新域名** `api.frankfurter.dev`） | 旧域名 301 跳转；新域名实测可用，为欧洲央行日频汇率 |
| 美股代码大小写 | — | 请求腾讯时必须保留大小写（`usNVDA`），已有回归测试锁住 | 小写 `usnvda` 会查不到（联调时踩到的坑） |
| 数据表 | 5 张 | 6 张：`users`、`portfolios`、`assets`、`holdings`、`daily_snapshots`、`fx_rates`；无 `ai_reports` | `assets` 增加 `pinyin`、`name_en`、`price_ts`、`price_source`、`sector_source`；快照加 USD 双计价，切基准币种不用反算 |
| 接口 | 5 组 | 18 个（见 §7 与 `docs/openapi.json`） | 补了 overview、market/status、market/refresh、snapshots、行业修正等 |

## 3. 目录结构

```
portfolio-app/
├── README.md                     ← 本文件
├── docs/
│   ├── openapi.json              ← OpenAPI 3.1 契约（Android 端照此对接）
│   └── sample-overview.json      ← 真实行情跑出来的 overview 响应样例
└── backend/
    ├── app/
    │   ├── main.py               ← 应用工厂 + lifespan（建表、种子用户、调度器）
    │   ├── config.py / db.py / models.py / schemas.py / deps.py / cache.py / container.py
    │   ├── timeutil.py           ← 跨时区交易时段判断（Asia/Shanghai / America/New_York）
    │   ├── scheduler.py          ← APScheduler：盘中轮询 / 汇率 / 每日快照
    │   ├── routers/              ← portfolios / holdings / assets / market
    │   └── services/
    │       ├── providers/        ← 腾讯行情、Finnhub 兜底、Frankfurter 汇率
    │       ├── market_service.py ← 缓存优先报价、降级链、元数据落库、汇率
    │       ├── search_service.py ← SmartBox 解析 + 本地目录合并排序
    │       ├── scoring.py        ← 确定性体检引擎（纯函数）
    │       ├── portfolio_service.py ← 聚合计算（纯函数）+ 数据库编排 + 快照
    │       └── sector.py         ← 行业/类型启发式分类
    ├── tests/                    ← 38 个测试：解析器 / 计算 / 体检 / 调度 / API 端到端
    ├── scripts/demo_flow.py      ← 真实行情演示脚本
    ├── Dockerfile / docker-compose.yml / .env.example / requirements.txt
    └── data/                     ← 本地 SQLite 文件（已 .gitignore）
```

## 4. 快速开始

### 本地跑（SQLite，零依赖，本环境已验证）

```bash
cd backend
python3 -m venv .venv && source .venv/bin/activate
pip install -r requirements.txt
cp .env.example .env            # 改掉 API_TOKEN
uvicorn app.main:app --port 8000
# 交互式文档: http://127.0.0.1:8000/docs

# 另开终端，跑一遍真实行情演示（建 3 个组合、7 笔持仓、体检、快照、刷新）
python scripts/demo_flow.py --token <你的 API_TOKEN>
# 自动化测试
pytest -q
```

### 生产（PostgreSQL 16 + Redis 7 + Docker Compose）

```bash
cd backend
echo "API_TOKEN=<一串长随机字符>" > .env      # docker compose 会读取
docker compose up -d --build
```

> 本机没有 Docker，`docker-compose.yml` 未在本环境实际启过；但代码对 PostgreSQL 的差异点已处理（`NUMERIC(18,6)`、`TIMESTAMPTZ`、`UUID`），且 SQLite 路径与它共用同一套 SQLAlchemy 模型。首次上 pg 建议先跑一遍 `pytest` + `demo_flow.py` 冒烟。

## 5. 核心口径与规则

### 5.1 折算
- 展示币种 USD：人民币资产 `÷ usd_cny`；展示币种 CNY：美元资产 `× usd_cny`。
- 所有金额/价格/股数/权重均为十进制字符串（如 `"1516.4400"`），客户端用 `BigDecimal(String)` 解析。
- 汇率来自 Frankfurter（欧洲央行日频，通常为上一交易日），每天 06:05 同步；接口失败时用库内最近一次汇率兜底，首启无汇率会报错。

### 5.2 今日盈亏（按市场分开）
- A 股：`Σ 股数 × (最新价 − A股昨收)`，单位 CNY；
- 美股：`Σ 股数 × (最新价 − 美股昨收)`，单位 USD；
- 每个市场另给 `amount_display`（折算到展示币种，仅供展示）与 `pct`（÷ 该市场昨收市值）；
- **两个市场的数字不做相加**。

### 5.3 健康分（初始 100，结果钳制 0-100）

| 规则 | 触发条件 | 灯 | 扣分 | 说明 |
| :--- | :--- | :--- | :--- | :--- |
| R1 单只个股集中度 | 非 ETF 单只股票权重 > 25% | 红 | 10 + 2×超出的每 5 个百分点，单只最多 20，本规则合计最多 30 | 每只超标个股各出一条预警 |
| R2 单一市场暴露 | A 股或美股占比 > 85% | 黄 | 8 | |
| R3 单一行业集中度 | 单一行业占比 > 40% | 红 | 10 + 2×超出的每 10 个百分点，单行业最多 15 | 「其他/未分类」、宽基指数、债券不算行业 |
| R4 防御资产不足 | 债券类（债券 ETF）占比 < 10% | 黄 | 8 | 无债券持仓时必然触发 |

评级：≥85 A 优秀；70–84 B 良好；55–69 C 一般；<55 D 需关注。空组合 `score=null`。

### 5.4 刷新节奏
- 盘中（A 股 09:30–11:30、13:00–15:00 北京时间；美股 09:30–16:00 纽约时间，自动处理夏令时）：每 60 秒批量刷新**有持仓**的该市场标的，行情缓存 TTL 75 秒。
- 休市：不轮询，读库内最新收盘价；持仓 `price_ts` 超过 4 天标 `stale=true`（覆盖周末）。
- 每日 05:35 写快照（此时美股已收盘，A 股也用上一交易日收盘价）；每日 06:05 同步汇率。
- 新增持仓 / 搜索 / 手动刷新时按需实时拉一次行情，并顺带把标的名称、类型、行业、拼音写入 `assets`。

## 6. 配置项（环境变量 / backend/.env）

| 变量 | 默认 | 说明 |
| :--- | :--- | :--- |
| `API_TOKEN` | dev-token-change-me | **必改**。客户端 Bearer Token |
| `DATABASE_URL` | sqlite+aiosqlite:///./data/portfolio.db | 生产用 `postgresql+asyncpg://…` |
| `REDIS_URL` | 空 | 空则用进程内 TTL 缓存 |
| `FINNHUB_API_KEY` | 空 | 可选，美股行情兜底 |
| `QUOTE_POLL_SECONDS` / `QUOTE_CACHE_TTL_SECONDS` | 60 / 75 | 轮询间隔 / 缓存 TTL |
| `SNAPSHOT_HOUR/MINUTE`、`FX_REFRESH_HOUR/MINUTE` | 05:35、06:05 | 北京时间 |
| `ENABLE_SCHEDULER` | true | 本地调试可关 |
| `DEFAULT_USER_ID` | 00000000-…-0001 | 单用户模式下数据归属 |

## 7. API 速查（完整字段见 `docs/openapi.json`）

统一前缀 `/api/v1`，除 `/healthz` 外都要 `Authorization: Bearer <API_TOKEN>`；错误格式 `{"detail": "中文提示"}`。

| 方法 | 路径 | 用途 | 对应界面 |
| :--- | :--- | :--- | :--- |
| GET | `/portfolios?currency=USD` | 组合列表 + 每个组合简要汇总 | 顶部 Tab 栏 |
| POST | `/portfolios` | 新建组合 `{name, base_currency}` | 「+」 |
| PATCH / DELETE | `/portfolios/{id}` | 改名 / 改基准币种 / 删除 | 设置 |
| GET | `/portfolios/overview?currency=USD` | 全部资产聚合视图 | 「全部资产」Tab |
| GET | `/portfolios/{id}/summary?currency=USD` | 单组合汇总（总资产、今日盈亏、健康分、预警、分布、持仓） | 首页卡片 + 体检页 |
| POST | `/portfolios/{id}/refresh?currency=` | 强制刷新该组合行情后返回汇总 | 下拉刷新 |
| POST | `/portfolios/{id}/holdings` | 新增持仓 `{symbol_key, quantity, avg_cost}`，重复标的自带 `merged=true` | 添加持仓页 |
| PUT / DELETE | `/portfolios/{id}/holdings/{holding_id}` | 改股数/成本、删持仓 | 持仓编辑 |
| GET | `/assets/search?q=&limit=&with_quote=` | 搜索（代码/中文名/拼音） | 搜索页 |
| GET / PATCH | `/assets/{symbol_key}` | 标的详情 / 手动修正行业 `{sector}` | 标的详情 |
| GET | `/market/status` | 汇率 + 各市场是否开市 + 服务器时间 | 顶部「汇率 7.24」「盘中同步中」徽标 |
| POST | `/market/refresh` | 刷新行情与汇率（可带 `{portfolio_id}` 只刷一个组合） | 下拉刷新（全部资产页） |
| GET | `/portfolios/{id}/snapshots?days=90&currency=` | 历史净值曲线 | 首页曲线 |
| POST | `/portfolios/{id}/snapshots` | 立即写今日快照 | 调试/手动 |
| GET | `/healthz` | 健康检查（免鉴权） | — |

**Android 端约定**
- `symbol_key` 固定 `市场前缀:代码`：`US:NVDA`、`US:BRK.B`、`CN:600519`。
- 行情时间 `price_ts` 为 UTC ISO8601（如 `2026-12-18T21:00:02Z`），展示时转本地时区。
- 涨跌配色（红涨绿跌 / 绿涨红跌）是纯客户端设置，接口只给正负号；基准展示币种通过 `currency` 参数传。
- 页面与底部导航的对应：**组合** = `overview` / `summary`；**体检** = `summary.health + summary.allocation`；**AI 诊断** = V1.1 再做（V1.0 该 Tab 可先占位或隐藏）；**设置** = 币种、配色、刷新间隔、Token 配置（本地）。

## 8. 真实行情联调结果（2026-12-21 早盘前，报价为 12-18 收盘价，USD/CNY = 6.7038）

演示组合：美股长持（NVDA 150@90、QQQ 38@580、TLT 60@95）+ A股红利（600519 100@1500、510300 5000@3.9）+ 股债平衡（511260 100@135、TLT 30@92）

- 全部资产（USD）：总资产 **$81,879.30**，累计收益 **+$10,581.34 (+14.84%)**，健康分 **80 (B)**
- 今日盈亏（分开）：A股 **+3,032.80 CNY (+1.66%)** ｜ 美股 **+$924.98 (+1.74%)**
- 预警：贵州茅台 27.6% (-10)、英伟达 25.9% (-10)，均为「单一个股集中度偏高」
- 搜索：`gzmt` → 贵州茅台；`nvda` → 英伟达；`国债` → 国债ETF 系列；均带实时价
- 下拉刷新：`updated=6, failed=[]`；每日快照写入与曲线查询正常

完整响应见 `docs/sample-overview.json`。

## 9. 已知限制（有意留到 V1.1 或需你确认）

1. **无节假日日历**：只按工作日 + 时段判断开市。节假日会多刷几次（拿到的是同一个收盘价，不影响正确性，只多耗几次请求）。
2. **行业分类是启发式**：常见美股/ETF/A 股查表，其余按名称关键词；未命中归「其他」且不参与行业预警。可在 App 里用 `PATCH /assets/{symbol_key}` 修正。
3. **汇率日频**：Frankfurter 是欧洲央行每日参考价，不是盘中实时汇率。
4. **搜索依赖腾讯 SmartBox 无 Key 接口**：可能随腾讯调整而失效；本地 assets 目录是冷启动（只有搜索过/持仓过的标的才有拼音缓存）。
5. **腾讯 A 股行情只返回 4 字短名**（如「贵州茅」）：完整名称来自搜索接口并已入库；直接手输代码新增持仓时名称可能是短名。
6. **未接 Alembic**：启动时 `create_all` 建表；上 Postgres 长期用建议补迁移脚本。
7. `/docs`、`/openapi.json` 未鉴权（方便联调）；上公网建议关掉或加网关保护。
8. 无多用户注册登录（单用户 Token）；上架前按之前说的补手机号登录 + 隐私政策 + 免责声明。

## 10. 下一步：Android 端

V1.0 界面与接口已一一对应（§7），Android 工程按原方案：Kotlin + Jetpack Compose (Material 3) + MVI + Hilt + Room + Retrofit + BigDecimal。需要先说明：**当前执行环境没有 Android SDK / Gradle**，我可以把工程代码写完，但编译打包 APK 需要在你本地 Android Studio 里做。

建议顺序：① 工程骨架 + 网络层 + Token 配置 → ② 首页（全部资产卡片、组合 Tab、持仓列表、红涨绿跌）→ ③ 添加持仓（搜索 + 录入）→ ④ 体检页（健康分、预警、四组分布图）→ ⑤ 设置页（币种、配色、刷新间隔）→ ⑥ 历史曲线。

V1.1 待办：单只债券静态模型、AI 脱敏诊断 + 缓存、历史 K 线（需另找不被 WAF 拦截的源）、节假日日历、ETF 持仓穿透。