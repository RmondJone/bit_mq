# 比特币合约智能量化交易系统 (BitQuant Brain) 实施计划 (v2.0 完整版)

> **For Gemini / Antigravity:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task.

**Goal:** 构建一个具备抗黑天鹅事件、严格执行收益/止损纪律（阶梯式 10%/20%/30%... 连续 2 次回落立即止盈、亏损超 10% 立即平仓换币）、集成主流大模型（DeepSeek/OpenAI/Claude/Gemini）作为决策大脑、支持多交易所（币安/OKX/Bybit）与高保真模拟仓、支持网页端在线配置所有 API Key 及参数热生效、提供 Docker 一键完整编排部署、具备 Next.js 实时遥测大屏的加密货币合约智能量化交易系统。

**Architecture:** 
- 前后端分离与容器化编排：
  - **前端 (`bit-mq-web`)**：采用 React + Next.js 14 (App Router) + TailwindCSS + Lucide 图标 + WebSocket 实时流，遵循 `src/lib/axios/NetWorkController.ts` 与模块化规范。
  - **后端 (`bit-mq-backend`)**：基于 Gradle 管理，采用 Spring Boot 3.2 + MySQL 8 + Redis 7 + RabbitMQ + MyBatis-Plus。划分为：实时行情流接入层、统一交易所适配层（含高保真模拟仓）、核心风控与动态状态机引擎、LLM 量化决策大脑适配器、系统运行时配置热生效中心、WebSocket/REST 遥测通信层。
  - **部署与配置 (`deploy/`)**：`docker-compose.yml` 一键编排 MySQL 8、Redis 7、RabbitMQ、Spring Boot 后端、Next.js 前端；支持网页端直接动态配置与持久化存储交易所 Key、大模型 Key 及交易参数，开箱即用。
- 遵循全局规则：所有接口仅支持 POST 和 GET；POST 统一使用 `@RequestBody` 实体 DTO；无 `@PathVariable`；响应实体均带 `@Schema` 注解；严禁使用 `Map` 返回；代码修改禁止 `git commit`。

**Tech Stack:** 
- Backend: Java 17/21, Spring Boot 3.2.x, Gradle 8.x, MySQL 8, Redis 7, RabbitMQ, MyBatis-Plus, SpringDoc OpenAPI, OkHttp3 / Netty WebSocket, BouncyCastle (AES-256-GCM)
- Frontend: Next.js 14+ (App Router), React 18, TypeScript, TailwindCSS, Lucide-react, ECharts / Lightweight-charts, Axios
- LLM Providers: DeepSeek (V3/R1), OpenAI (GPT-4o), Anthropic (Claude 3.5 Sonnet), Google Gemini (Gemini 2.5), Ollama
- DevOps: Docker, Docker Compose, Multi-stage Dockerfile, Shell scripts

---

### 系统核心架构与数据流图

```mermaid
flowchart TD
    subgraph UI ["前端控制面板 (Next.js 14 App Router)"]
        Dashboard["量化监控大屏 / 实时遥测"]
        StrategyPanel["策略控制 & 紧急急停 (Kill Switch)"]
        LlmTerminal["LLM 决策思维流与置信度终端"]
        ConfigModal["系统设置中心 (交易所 Key / 大模型 Key 在线配置)"]
        OrderHistory["历史开仓与盈亏报表"]
    end

    subgraph Backend ["后端引擎 (Spring Boot 3.2 + Gradle)"]
        ConfigCenter["运行时动态配置中心 (AES-256 加密落库 & 内存热更新)"]
        WebSocketHub["WebSocket 遥测推送网关"]
        RestController["REST 接口层 (仅 POST/GET, 无 PathVariable)"]
        
        subgraph CoreEngine ["核心量化与风控引擎"]
            StateMachine["策略状态机 (StrategyStateMachine)"]
            LadderProfitRule["阶梯保盈止盈规则 (10%/20%/30%... 连续2次回落)"]
            StopLossRule["10% 硬止损与冷冻池规则"]
            BlackSwanGuard["黑天鹅与流动性熔断守卫"]
            Scanner["多币种机会扫描器 (BTC/ETH/SOL)"]
        end

        subgraph Brain ["大模型量化大脑"]
            PromptBuilder["量化上下文 Prompt 编排器"]
            LlmRouter["多模型适配网关 (DeepSeek/GPT-4o/Claude/Gemini)"]
            SchemaGuard["结构化 JSON 校验与安全门禁"]
        end

        subgraph ExchangeLayer ["统一交易所网关"]
            GatewayFactory["ExchangeGatewayFactory (无缝热切换)"]
            BinanceGateway["Binance 期货官方网关"]
            OkxGateway["OKX 永续官方网关"]
            BybitGateway["Bybit 合约官方网关"]
            PaperEngine["高保真模拟撮合引擎 (深度滑点+费率)"]
        end
    end

    subgraph Infra ["基础设施 (Docker 一键编排)"]
        MySQL[(MySQL 8.0 持久化存储)]
        Redis[(Redis 7.0 状态缓存)]
        RabbitMQ[(RabbitMQ 异步事件总线)]
    end

    UI <-->|WebSocket 实时推送 & REST API| Backend
    ConfigModal -.->|在线修改 API Key / 模型配置| ConfigCenter
    ConfigCenter -->|动态热刷新凭证| ExchangeLayer
    ConfigCenter -->|动态热刷新 Token| Brain
    Backend <--> Infra
    MarketData["交易所 WebSocket 行情流"] --> CoreEngine
    CoreEngine --> Brain
    Brain --> CoreEngine
    CoreEngine --> ExchangeLayer
    ExchangeLayer --> External["币安 / 欧易 / Bybit / 模拟撮合池"]
```

---

### 交易策略与风控数学模型规范

1. **阶梯式动态移动止盈策略 (Tiered Ladder Trailing Stop-Profit，10%/20%/30%... 连续 2 次回落止盈)**：
   - **阶梯阈值动态晋级**：定义动态止盈阶梯集 $T = \{10\%, 20\%, 30\%, 40\%, \dots\}$。当前最高达到的阶梯记为 $T_{current}$（初始为 0）。
   - **晋级机制**：
     - 当持仓收益率首次达到或突破某一新阶梯（例如首次达到 +20.0%），$T_{current}$ 自动提升至 20%，同时**重置回落计数器**（`retrace_count = 0`），以此类推（达到 30% 则锁住 30%）；
   - **回落判定与滤波（防微秒级噪点误杀）**：
     - **定义**：当持仓收益率从高于 $T_{current}$ 回落跌破 $T_{current}$ 时，计为 1 次有效回落；
     - **滤波机制**：为了防止在 20.0% 临界点因单个 Tick 微小抖动（如 20.01% -> 19.99% -> 20.01% -> 19.99% 在 0.5 秒内发生）导致过早误平仓，系统引入**时间/形态确认窗**（单次跌破需在时间窗口内维持确认，或反弹未突破后再次击穿，判定为第 2 次回落）；
     - 当达到连续 2 次回落后，立即下达**市价止盈单（Take-Profit Market Order）**，锁定该阶梯的丰厚利润。
   - **高位极端回撤兜底保护（可选附加）**：
     - 若收益率曾冲高至接近下一档（例如冲到 29.5%，未触发 30% 档位），避免利润从 29.5% 一路回吐至 20%，系统支持配置“峰值动态回撤保护”（如从高点回撤超 30% 且收益仍高于上一档时提前收割）。
   - **极端跳空保护**：
     - 若遇到突发闪崩，价格直接击穿当前阶梯并向下跳空跌落（如直接跌破上一阶梯），无需等待第 2 次回落，系统触发最高优先级止盈保护。

2. **严格硬止损策略 (亏损 > 10% 立即平仓)**：
   - 监控引擎以 500ms~1000ms 频率高频采样标记价格（Mark Price）；
   - 一旦当前持仓亏损达到或超过 **-10.0%**（`current_roi <= -0.10`），立即触发最高优先级**市价强平止损**（`CLOSE_STOP_LOSS_10PCT`）；
   - 本地规则引擎与交易所预埋 Stop-Market 保护单双重兜底，避免单点故障；
   - 平仓完成后当前币种进入 15~30 分钟冷却观察池，防止震荡行情来回割肉。

3. **抗黑天鹅事件矩阵 (Black Swan Circuit Breaker Matrix)**：
   - **穿仓与流动性防护**：强制采用**逐仓模式（Isolated Margin）**，单笔最大风险敞口严格限制在账户总权益的 5%~10%，杠杆建议 2x~5x（最高不超过 10x），从底层数学上彻底杜绝单次黑天鹅插针导致整个账户爆仓。
   - **点差与深度异常熔断**：开仓前检验买一卖一点差（Bid-Ask Spread）与深度，若点差超过 0.3% 或深度剧烈萎缩，自动进入熔断防守，禁止新开仓。
   - **极端行情波动熔断 (ATR Spike Filter)**：当 1 分钟 ATR（真实波幅）超过过去 1 小时均值的 400% 时，判定为黑天鹅异动行情，自动暂停开仓，已持仓位收紧止损。
   - **网络与交易所故障熔断**：实时心跳监测（Heartbeat < 2000ms），若连续 3 次心跳丢失，自动触发安全挂起，并保留交易所端预挂的物理止损单。
   - **单日最大回撤熔断 (Daily Drawdown Kill Switch)**：单日累计亏损若触达 15%，触发全天量化熔断，停止一切新交易并平仓避险。

4. **多币种动态轮动引擎 (Multi-Coin Opportunity Scanner)**：
   - 监控池覆盖主流币种：BTC、ETH、SOL、BNB、DOGE 等；
   - 平仓后自动切入 `SCANNING_CANDIDATES` 状态，对池内各币种计算：EMA20/50 顺势指标、RSI 超卖反弹、资金费率（Funding Rate 异常）、24h 交易量与主力持仓量（OI）；
   - 联动 LLM 量化大脑进行综合多维研判，生成多空买入评分，筛选出最佳入场时机与币种。

5. **大模型量化大脑 (LLM Decision Engine)**：
   - 支持主流模型热切换：DeepSeek-V3 / DeepSeek-R1、OpenAI GPT-4o、Claude 3.5 Sonnet、Google Gemini 等；
   - 结构化 Prompt 工程：将多周期 K 线、当前技术指标、买卖盘口深度比、宏观情绪指标打包输入大模型；
   - 强约束输出 JSON Schema：大模型输出 `decision` (OPEN_LONG/OPEN_SHORT/HOLD/CLOSE)、`confidence` (0.0~1.0)、`reasoning`、`suggested_leverage`；
   - **安全门禁机制 (Guardrail)**：大模型的建议必须经过 Java 核心风控规则验证，AI 无法突破 10% 止损与阶梯回退止盈的铁律。

---

## 任务拆解与实施路线 (Task-by-Task Implementation Plan)

### Task 1: 项目骨架初始化与基础规范配置

**Files:**
- Create: `bit-mq-backend/build.gradle`
- Create: `bit-mq-backend/settings.gradle`
- Create: `bit-mq-backend/src/main/resources/application.yml`
- Create: `bit-mq-backend/src/main/resources/application-dev.yml`
- Create: `bit-mq-backend/src/main/java/com/bitmq/BitMqApplication.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/common/response/Result.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/common/exception/GlobalExceptionHandler.java`
- Create: `bit-mq-web/package.json`
- Create: `bit-mq-web/tsconfig.json`
- Create: `bit-mq-web/next.config.js`
- Create: `bit-mq-web/tailwind.config.ts`

**Details:**
1. 配置 Spring Boot 3.2.x 与 Java 17/21，引入 MySQL、Redis、RabbitMQ、MyBatis-Plus、SpringDoc OpenAPI、Lombok、OkHttp、BouncyCastle 加密依赖。
2. 统一全局响应封装 `Result<T>` 与通用异常拦截器，遵守 `@Schema` 文档注解规范。
3. 初始化 Next.js 14 (App Router) 前端项目，配置 TailwindCSS、TypeScript、Lucide-react 图标库。
4. 验证测试：运行 `./gradlew compileJava` 验证后端构建；运行 `npx tsc --noEmit` 验证前端规范。

---

### Task 2: 数据库设计与 Flyway 数据库迁移 (含在线配置表)

**Files:**
- Create: `bit-mq-backend/src/main/resources/db/migration/V1__init_quant_schema.sql`
- Create: `bit-mq-backend/src/main/java/com/bitmq/domain/entity/SystemConfig.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/domain/entity/ExchangeAccount.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/domain/entity/TradingPosition.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/domain/entity/TradeOrder.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/domain/entity/StrategyConfig.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/domain/entity/LlmDecisionLog.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/mapper/SystemConfigMapper.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/mapper/ExchangeAccountMapper.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/mapper/TradingPositionMapper.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/mapper/TradeOrderMapper.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/mapper/StrategyConfigMapper.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/mapper/LlmDecisionLogMapper.java`

**Details:**
1. 编写 Flyway 脚本创建核心表：
   - `t_system_config`: 运行时动态配置表（配置项分组、配置键、加密配置值、配置说明，用于网页端在线配置大模型 Key、代理、通知等）；
   - `t_exchange_account`: 交易所凭证表（交易所类型 Binance/OKX/Bybit、API Key、Secret、Passphrase AES-256 加密存储、是否模拟仓、连接状态）；
   - `t_strategy_config`: 策略运行参数表（当前状态 RUNNING/PAUSED/STOPPED、目标币种池、阶梯止盈间隔、止损百分比 10%、逐仓杠杆倍数、选择的大模型提供商）；
   - `t_trading_position`: 当前实时持仓表（交易所、币种、方向 LONG/SHORT、开仓均价、持仓数量、保证金、标记价格、未实现盈亏百分比、当前最高锁利阶梯、已回落次数、持仓状态）；
   - `t_trade_order`: 历史订单与平仓明细表（入场出场价格、成交额、手续费、盈亏金额、盈亏比例、平仓原因如 `STOP_LOSS_10` / `TAKE_PROFIT_LADDER` / `MANUAL_KILL` / `BLACK_SWAN_CIRCUIT`）；
   - `t_llm_decision_log`: 大模型决策记录表（模型名称、市场输入快照、Prompt、原始回复 JSON、解析结果、风控放行/拦截记录）。
2. 配置 MyBatis-Plus 实体对象与 BaseMapper。

---

### Task 3: 系统运行时配置中心与参数热加载服务 (In-System Hot Config)

**Files:**
- Create: `bit-mq-backend/src/main/java/com/bitmq/config/security/AesCryptoUtil.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/config/dynamic/DynamicConfigService.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/config/dynamic/event/ConfigChangeEvent.java`

**Details:**
1. `AesCryptoUtil`：基于 AES-256-GCM 算法对交易所 Key、Secret、Passphrase 以及大模型 API Key 进行高安全加密与解密；
2. `DynamicConfigService`：
   - 支持启动时从环境变量/数据库加载默认配置；
   - 支持网页端在线更新配置（如即时更换 DeepSeek Key 或币安 Key）；
   - 发送 Spring 内部 `ConfigChangeEvent`，动态通知交易所网关和 LLM 客户端热刷新实例，**无需重启应用**。

---

### Task 4: 交易所统一网关层与高保真模拟撮合引擎 (Exchange Gateway & Paper Trading)

**Files:**
- Create: `bit-mq-backend/src/main/java/com/bitmq/exchange/gateway/ExchangeGateway.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/exchange/gateway/BinanceFuturesGateway.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/exchange/gateway/OkxFuturesGateway.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/exchange/gateway/BybitFuturesGateway.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/exchange/gateway/PaperTradingGateway.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/exchange/factory/ExchangeGatewayFactory.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/exchange/model/ExchangeOrderParam.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/exchange/model/ExchangeOrderResult.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/exchange/model/ExchangePositionInfo.java`

**Details:**
1. 抽象 `ExchangeGateway` 标准接口：`getBalance()`, `getPosition(symbol)`, `placeOrder(param)`, `cancelOrder(id)`, `setLeverage(symbol, lev)`, `setMarginMode(symbol, mode)`。
2. 实现 `PaperTradingGateway`（高保真模拟仓）：
   - 支持独立初始模拟资金（默认 10,000 USDT），支持网页一键重置；
   - 对接实时行情价格，模拟真实交易费率（Maker 0.02% / Taker 0.05%）；
   - 引入滑点模型（根据盘口深度动态模拟 0.02%~0.05% 滑点），准确度量实战损益；
   - 实时演算持仓强平价、未实现盈亏与已实现盈亏。
3. 实现 Binance（官方 connector）、OKX（V5 统一接口）、Bybit（V5 标准接口）真实网关封装与自动重连。

---

### Task 5: 实时行情流订阅与多维技术指标计算模块

**Files:**
- Create: `bit-mq-backend/src/main/java/com/bitmq/market/client/MarketWebSocketClient.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/market/service/MarketDataService.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/market/indicator/TechnicalIndicatorCalculator.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/market/model/MarketSnapshot.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/market/model/KlineBar.java`

**Details:**
1. 构建基于 Netty / OkHttp 的多交易所 WebSocket 行情订阅客户端：
   - 订阅目标币种（BTCUSDT, ETHUSDT, SOLUSDT 等）的 1s 聚合成交、Mark Price、OrderBook 深度切片；
   - 支持毫秒级断线自动重连与丢包对齐。
2. 技术指标计算器 `TechnicalIndicatorCalculator`：
   - 滑动窗口计算 EMA (20, 50, 200)、MACD (12, 26, 9)、RSI (14)、布林带、ATR (真实波幅) 与盘口买卖失衡率。
3. 聚合生成 `MarketSnapshot` 供决策大脑与风控引擎使用。

---

### Task 6: 阶梯保盈策略状态机与黑天鹅风控引擎

**Files:**
- Create: `bit-mq-backend/src/main/java/com/bitmq/strategy/engine/QuantStrategyEngine.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/strategy/statemachine/StrategyStateMachine.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/strategy/statemachine/StrategyState.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/strategy/risk/BlackSwanRiskGuard.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/strategy/scanner/CandidateCoinScanner.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/strategy/rule/LadderRetraceProfitRule.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/strategy/rule/HardStopLossRule.java`

**Details:**
1. 实现核心阶梯止盈规则（`LadderRetraceProfitRule`）：
   - 追踪当前最高利润阶梯 $T_{current} \in \{10\%, 20\%, 30\%, \dots\}$；
   - 突破新阶梯时晋级并清空回落计数；
   - 跌破当前阶梯时，经过时间/反抽确认记录回落次数；连续 2 次回落触发市价止盈；
   - 极端跳空跌破直接市价平仓。
2. 严格硬止损规则（`HardStopLossRule`）：
   - 亏损达到 -10.0% 时最高优先级市价全平，进入冷却池，切入多币种候选扫描。
3. 黑天鹅防御机制（`BlackSwanRiskGuard`）：
   - 逐仓保证金模式、点差 > 0.3% 禁止入场、1分钟 ATR 激增 400% 熔断、心跳丢失保护、单日累计亏损 15% 熔断。

---

### Task 7: LLM 量化大脑决策引擎 (Quant Brain)

**Files:**
- Create: `bit-mq-backend/src/main/java/com/bitmq/brain/client/LlmClient.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/brain/client/DeepSeekLlmClient.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/brain/client/OpenAiLlmClient.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/brain/client/ClaudeLlmClient.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/brain/client/GeminiLlmClient.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/brain/prompt/QuantPromptBuilder.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/brain/parser/LlmDecisionParser.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/brain/dto/LlmDecisionDto.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/brain/service/QuantBrainService.java`

**Details:**
1. 统一多模型接口 `LlmClient`：动态根据系统在线配置加载 API Key 和 Base URL；
2. 编排多维度市场指标构建 Prompt，输出严格结构化 JSON（操作方向、置信度、核心逻辑、风险提示）；
3. 引入硬规则安全守卫：AI 建议不可超越硬止损与阶梯止盈红线；全量推理记录持久化入库。

---

### Task 8: 统一 RESTful Controller 与 WebSocket 实时遥测服务

**Files:**
- Create: `bit-mq-backend/src/main/java/com/bitmq/controller/AppStrategyController.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/controller/AppPositionController.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/controller/AppConfigController.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/controller/AppTradeHistoryController.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/controller/AppLlmBrainController.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/domain/dto/*.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/websocket/QuantTelemetryWebSocketHandler.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/websocket/dto/TelemetryMessageDto.java`

**Details:**
1. 严格遵循全局规范：仅 POST/GET、POST 全部入参在 `@RequestBody` DTO、无 `@RequestParam`、无 `@PathVariable`、返回实体必须使用 DTO 且标注 `@Schema`、严禁使用 `Map` 返回。
2. 核心接口提供：策略启停、紧急急停 (Kill Switch)、实时持仓回传、在线配置存取与脱敏回显、大模型决策历史追溯。
3. WebSocket 实时推送最新行情、持仓未实现收益率、阶梯保盈状态、回退触发进度（0/2, 1/2）。

---

### Task 9: Next.js 前端控制面板开发 (`bit-mq-web`)

**Files:**
- Create: `bit-mq-web/src/lib/axios/axios.ts`
- Create: `bit-mq-web/src/lib/axios/types.ts`
- Create: `bit-mq-web/src/lib/axios/NetWorkController.ts`
- Create: `bit-mq-web/src/lib/modules/**/models/request/*.request.ts`
- Create: `bit-mq-web/src/lib/modules/**/models/response/*.response.ts`
- Create: `bit-mq-web/src/app/layout.tsx`
- Create: `bit-mq-web/src/app/page.tsx`
- Create: `bit-mq-web/src/components/dashboard/OverviewHeader.tsx`
- Create: `bit-mq-web/src/components/dashboard/LivePositionCard.tsx`
- Create: `bit-mq-web/src/components/dashboard/StrategyControlPanel.tsx`
- Create: `bit-mq-web/src/components/dashboard/LlmBrainTerminal.tsx`
- Create: `bit-mq-web/src/components/dashboard/TradeHistoryTable.tsx`
- Create: `bit-mq-web/src/components/dashboard/SystemSettingsModal.tsx`
- Create: `bit-mq-web/src/hooks/useQuantTelemetry.ts`

**Details:**
1. 严格遵守 React 规则：所有请求集中在 `NetWorkController.ts`，方法以 `handleXxx`、`renderXxx` 命名，每个方法小于 100 行，使用 `function fn()` 声明，验证使用 `npx tsc --noEmit`。
2. 页面包含：
   - 概览顶栏（总资产、今日收益、模拟盘/实盘标签、一键紧急急停）；
   - 实时持仓卡片（当前开仓实时回传、阶梯止盈状态指示条、回落计数器 0/2 或 1/2、一键平仓）；
   - 策略控制面板（多币种池多选、杠杆倍数、策略启停、模拟盘切换）；
   - LLM 大脑终端（实时推理链与置信度仪表盘）；
   - **系统配置弹窗（SystemSettingsModal）**：直接在界面上配置币安/欧易/Bybit 的 Key/Secret/Passphrase，配置 DeepSeek/OpenAI/Claude/Gemini 的 Key 及 API Endpoint，支持模拟盘资金一键重置；
   - 历史开仓交易记录表格（展示出入场价、收益率、平仓具体原因标签）。

---

### Task 10: Docker 一键编排容器化部署与环境变量配置

**Files:**
- Create: `deploy/docker-compose.yml`
- Create: `deploy/Dockerfile.backend`
- Create: `deploy/Dockerfile.web`
- Create: `deploy/.env.example`
- Create: `deploy/start.sh`
- Create: `deploy/init-db/01-init.sql`

**Details:**
1. 编写生产级 `docker-compose.yml`：
   - `mysql`：MySQL 8.0 数据库，挂载持久化卷与初始化 SQL 脚本；
   - `redis`：Redis 7.0 缓存，配置密码保护；
   - `rabbitmq`：RabbitMQ 3.12 消息队列，服务端口 3357，带可视化管理界面（端口 3358）；
   - `bit-mq-backend`：多阶段构建 Spring Boot Jar，注入 MySQL/Redis/RabbitMQ 环境变量，暴露 3301 端口与 WebSocket 通道；
   - `bit-mq-web`：Next.js 14 Standalone 极简镜像，暴露 3300 端口。
2. 提供一键启动脚本 `deploy/start.sh`：自动检查 Docker 环境、生成默认 `.env`、执行 `docker compose up -d --build`，实现开箱即用。

---

### Task 11: 单元测试、模拟盘闭环演练与端到端验证

**Files:**
- Create: `bit-mq-backend/src/test/java/com/bitmq/strategy/LadderRetraceProfitRuleTest.java`
- Create: `bit-mq-backend/src/test/java/com/bitmq/strategy/HardStopLossRuleTest.java`
- Create: `bit-mq-backend/src/test/java/com/bitmq/strategy/BlackSwanRiskGuardTest.java`
- Create: `bit-mq-backend/src/test/java/com/bitmq/exchange/PaperTradingEngineTest.java`
- Create: `bit-mq-backend/src/test/java/com/bitmq/brain/LlmDecisionParserTest.java`

**Details:**
1. 编写阶梯止盈测试：验证收益率达到 21% -> 回落至 19.8%（第1次）-> 反弹 20.5% -> 再次回落至 19.5%（第2次）-> 严格触发市价止盈；
2. 验证硬止损、模拟撮合滑点扣费、大模型安全门禁拦截；
3. 验证 Docker 容器间网络连通性与前后端实时 WebSocket 数据流。
