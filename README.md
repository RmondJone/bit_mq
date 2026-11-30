# BitQuant 量化交易系统 - 核心业务与风控机制文档

本文档详细说明了系统的两大核心闭环流程：**开仓决策全流程** 与 **持仓监控及止盈止损全流程**。

---

## 一、 开仓决策核心流程

### 1. 开仓决策流程图

```mermaid
flowchart TD
    Start(["定时调度 strategyTickLoop (每秒轮询)"]) --> CheckRunning{"策略状态是否为 RUNNING?"}

    CheckRunning -- 否 --> EndLoop(["结束本轮轮询"])
    CheckRunning -- 是 --> MonitorOpen["同步交易所真实持仓并全量监控现有持仓<br/>(ATR止损 / 移动保本 / 阶梯止盈 / 动态离场巡检)"]
    MonitorOpen --> CheckHoldingCount{"活动持仓数量 < 最大允许持仓数 maxActivePositions (默认2)?"}
    CheckHoldingCount -- 否 (仓位已满) --> EndLoop
    CheckHoldingCount -- 是 (存在空闲槽位) --> CheckGlobalInterval{"距上次成功开仓 >= 全局间隔 30秒?"}
    CheckGlobalInterval -- 否 --> EndLoop

    CheckGlobalInterval -- 是 --> ReadTf["读取策略配置 K 线周期组合 klineTimeframes<br/>(支持 1m/5m/15m/1h/4h/1d 多选，默认 15m,1h,4h)"]
    ReadTf --> ScanCandidate["扫描候选币种列表 (targetSymbols)"]
    ScanCandidate --> FilterExcluded["过滤不支持交易对、已持仓币种 (holdingSymbols)<br/>与冷却期币种 (止损60m / AI离场30m / 止盈保本15m / 观望拦截60s)"]
    FilterExcluded --> CheckAvailableCoins{"是否有可开仓的目标候选币?"}
    CheckAvailableCoins -- 否 --> EndLoop

    CheckAvailableCoins -- 是 --> CheckThrottle{"距离上次 LLM 研判是否达到动态节流阈值?<br/>(1m→15s, 5m→20s, 15m→30s, 1h→45s, 4h+→60s)"}
    CheckThrottle -- 否 --> EndLoop

    CheckThrottle -- 是 --> CalcMtfScore["拉取多周期真实 K 线 (300根/周期) 并联合动量打分<br/>选出最优候选币种 (activeSymbol)"]
    CalcMtfScore --> BuildTopDownPrompt["构建自上而下 (Top-Down) 多周期 Prompt:<br/>严禁 CHOPPY 震荡追单与贴脸阻击位(<0.8%)开仓<br/>注入精确指标 + 近期紧凑 OHLCV + 跨周期关键价位"]
    BuildTopDownPrompt --> EvalBrain["调用大模型大脑 QuantBrainService.evaluateSymbol"]
    EvalBrain --> ModelCount{"配置的大模型数量?"}

    %% 单模型模式
    ModelCount -- 单模型 --> SingleLLM["单模型执行 Top-Down 多周期推演<br/>(无 Key 或异常时降级至多周期本地量化引擎)"]
    SingleLLM --> HardGate

    %% 双模型交叉验证
    ModelCount -- 双模型 --> DualLLM["Model A 与 Model B 双模型独立推演"]
    DualLLM --> CheckDirection{"两模型方向是否完全一致? (同为 BUY_LONG 或同为 SELL_SHORT)"}
    CheckDirection -- 否 (分歧) --> HoldDualDiff["降级为 HOLD (双模型分歧拦截，冷却 60s)"] --> EndLoop
    CheckDirection -- 是 (共识) --> HardGate

    %% 代码层硬风控门禁
    HardGate{"代码层硬风控门禁 validateHardEntryRiskGates:<br/>1. 置信度 >= 80% (单模型及双模型均满足)<br/>2. BlackSwanRiskGuard 点差 <= 0.3% 且杠杆 1x~10x<br/>3. 非 CHOPPY / EXTREME_VOLATILE 震荡极端体制<br/>4. 非大周期明确主趋势逆势 & 非结构周期 RSI>70/<32 极值<br/>5. 开仓方向距最近 [强] 阻击位空间 >= 0.8%"}

    HardGate -- 不通过 --> InterceptHard["代码硬风控拦截 (强制降级 HOLD，冷却 60s)"] --> EndLoop
    %% 资金预算与槽位均分仓控 (保持不变)
    HardGate -- 通过 --> CalcSafetyBuffer["核算风控安全垫与可投预算:<br/>safetyBuffer = max(可用余额 * 15%, 5 USDT)<br/>investableBudget = 可用余额 - safetyBuffer"]
    CalcSafetyBuffer --> CheckBudget{"investableBudget >= 单仓最低要求 minMarginAmount (默认 10 USDT)?"}
    CheckBudget -- 否 --> InterceptBudget["可用预算不足单仓最低门槛，暂不开新仓"] --> EndLoop

    CheckBudget -- 是 --> CalcSlotMargin["动态槽位均分计算:<br/>remainingSlots = maxActivePositions - 当前活动持仓数<br/>rawSlotMargin = investableBudget / remainingSlots<br/>marginToUse = max(rawSlotMargin, minMarginAmount)"]
    CalcSlotMargin --> CalcAtrStop["纯代码 ATR 安全杠杆与动态止损:<br/>按结构周期(优先1h) 2.0x ATR (限制1.2%~4.5%价差) 计算止损比例<br/>与硬止损上限(10%)取严，并反推安全杠杆上限"]

    CalcAtrStop --> SyncLev["同步保证金模式与杠杆到交易所并提交市价单 (MARKET + 附带止损条件单)"]
    SyncLev --> OrderSuccess{"下单是否成功?"}
    OrderSuccess -- 否 --> RecordFail["记录失败日志，进入冷却 (2m / 不支持合约 10m)"] --> EndLoop
    OrderSuccess -- 是 --> InsertPosition["拉取真实成交快照，写入 TradingPosition (OPEN) 与成交记录<br/>更新全局开仓时间戳 lastSuccessfulOpenTimeMs"]
    InsertPosition --> SwitchState["策略状态切换为持仓监控 (MONITORING_NORMAL)"] --> EndLoop
```

### 2. 开仓节点核心说明
1. **并发槽位管理与开仓节流**：
   * 支持多币种并发持仓（默认最大 `2` 仓，可在面板自由配置 `1~5` 仓，完全按面板设置的 `maxActivePositions` 执行不做同向数量限制），已持仓币种（`holdingSymbols`）严格排他不重复加仓；
   * **全局开仓冷却**：任意两笔开仓之间至少间隔 **`30 秒`**，防止同一秒并发触发冲突，见 [QuantStrategyEngine.java](bit-mq-backend/src/main/java/com/bitmq/strategy/engine/QuantStrategyEngine.java#L455-L545)。
2. **多周期真实 K 线与防追单 Top-Down 研判**：
   * 按配置周期（默认 `15m, 1h, 4h`）从交易所拉取最近 **300 根真实历史 K 线** 计算 `EMA(20/50/200)`、`RSI(14)`、`MACD`、`ATR(14)`、布林带、局部量比与跨周期 `[强]/[短]` 阻击位，见 [MarketDataService.java](bit-mq-backend/src/main/java/com/bitmq/market/service/MarketDataService.java#L366-L699) 与 [QuantPromptBuilder.java](bit-mq-backend/src/main/java/com/bitmq/brain/prompt/QuantPromptBuilder.java#L36-L86)；
   * 提示词严禁 `CHOPPY` 震荡市追单，取消旧版“放量突破豁免空间限制”漏洞，明确要求开仓方向距下一 `[强]` 阻击位空间 **`>= 0.8%`**，且拒绝中周期 `RSI > 70` 追高 / `RSI < 32` 地板追空。
3. **多周期选币、节流与分级冷却**：
   * 依据最小选中周期动态节流（`1m→15s`、`5m→20s`、`15m→30s`、`1h→45s`、`4h/1d→60s`）；
   * 分级冷却保护：**止损冷却 `60 分钟`**、**AI 动态反转平仓冷却 `30 分钟`**、**止盈/保本冷却 `15 分钟`**、**观望 `HOLD`/风控拦截冷却 `60 秒`**，见 [CandidateCoinScanner.java](bit-mq-backend/src/main/java/com/bitmq/strategy/scanner/CandidateCoinScanner.java#L27-L115)。
4. **代码层硬风控门禁（不轻信 LLM 主观打分）**：
   * 即使大模型给出 `>= 80%` 置信度，仍由 [QuantBrainService.java](bit-mq-backend/src/main/java/com/bitmq/brain/service/QuantBrainService.java#L496-L580) 的 `validateHardEntryRiskGates` 执行代码级硬校验：
     * 双模型模式需方向 100% 一致且各自与均值均 `>= 80%`；
     * `BlackSwanRiskGuard` 点差 `<= 0.3%`、杠杆 `1x~10x`；
     * `marketRegime` 为 `CHOPPY` 或 `EXTREME_VOLATILE` 直接拦截；
     * 大周期明确多/空排列时直接拦截逆势反向开单；
     * 结构周期 `RSI > 70` 拦截追多、`RSI < 32` 拦截追空；
     * 通过 `findNearestStrongObstacleDistancePct` 实算距最近 `[强]` 支撑/阻力距离 `< 0.8%` 直接拦截。
5. **杠杆上限控制与纯代码 ATR 动态止损（24 小时持续运行无日熔断阻断）**：
   * **杠杆双重约束**：面板配置的 `leverage` 作为最大杠杆上限（且系统风控封顶 `10x`），大模型给出的 `suggestedLeverage` 不可超过面板上限，同时受 [HardStopLossRule.java](bit-mq-backend/src/main/java/com/bitmq/strategy/rule/HardStopLossRule.java#L35-L84) 的 ATR 安全杠杆与波动率保护二次收紧；
   * 开仓杠杆与止损由纯代码确定性计算：按结构周期（优先 `1h`）`2.0x ATR`（价格止损距限制在 `1.2%~4.5%`）与硬止损上限（`-10%`）取严，同步下发交易所止损条件单；
   * 策略引擎不设单日净回撤或连亏停机熔断，保持 24 小时全天候扫描捕捉市场机会（仅在黑天鹅点差/杠杆异常与单币种分级冷却期间跳过）。
6. **动态槽位资金分配与 15% 安全垫**：
   * 自动扣除 **$15\%$ 或最低 $5\text{ USDT}$** 作为安全缓冲垫，剩余预算由可用槽位均分，单仓最低保证不低于 `minMarginAmount`（默认 `10 USDT`），见 [QuantStrategyEngine.java](bit-mq-backend/src/main/java/com/bitmq/strategy/engine/QuantStrategyEngine.java#L562-L615)。

---

## 二、 持仓监控与止盈止损全流程

当系统存在 `OPEN` 状态的活动持仓时，每秒轮询触发 `monitorActivePosition` 进入盯盘风控闭环，包含 **纯代码 ATR/硬止损**、**+4% 初级保本 / +5.5% 锁 4% 高阶保本（含急跌 1 次强平）**、**+6% 平滑阶梯锁盈** 与 **周期性动态离场复核** 四重防线，基于 `PositionPnLCalculator` 实时扣除双边手续费与累计资金费。

### 1. 止盈止损流转流程图

```mermaid
flowchart TD
    Tick(["定时调度 tick (发现 activePosition 存在)"]) --> FetchPrice["获取最新价格与资金费率，由 PositionPnLCalculator 计算毛利、双边手续费、累计资金费与真实净收益率 (currentNetRoi)"]
    FetchPrice --> CheckFundingCycle{"是否距上次资金费结算达到 8 小时周期?"}
    CheckFundingCycle -- 是 --> SettleFunding["执行资金费周期累计结算 (多头/空头对冲)<br/>更新 position.accumulatedFundingFee"] --> UpdatePeak
    CheckFundingCycle -- 否 --> UpdatePeak["更新持仓峰值净收益率 peakPnlPct"]

    %% 第一道防线：ATR 动态止损 + 净值硬止损
    UpdatePeak --> CheckHardStop{"检查 HardStopLossRule.shouldFallbackStopLoss:<br/>净亏损触及阈值或标记价跌破 ATR 止损线?"}

    CheckHardStop -- 是 (触发止损) --> ExecStopLoss["立即执行市价平仓 (STOP_LOSS_ATR_OR_10PCT)"]
    ExecStopLoss --> CoolDownSL["币种加入冷却观察池: 冷却 60 分钟"]
    CoolDownSL --> ResetScanSL["策略状态重置为 SCANNING，持仓更新为 CLOSED"]
    ResetScanSL --> EndTick(["结束本轮轮询"])

    %% 第二道防线：+6% 阶梯锁盈 & 两级移动保本 (+4%->+0.5% / +5.5%->+4%)
    CheckHardStop -- 否 --> CheckFreshSnap{"持仓快照时间戳是否已更新?<br/>(避免 1.2s 缓存内对同一快照重复计入回落次数)"}
    CheckFreshSnap -- 否 (命中同批缓存) --> DynamicExitCheck
    CheckFreshSnap -- 是 --> EvalLadder["LadderRetraceProfitRule.evaluate (传入 currentNetRoi 与 peakPnlPct)"]

    EvalLadder --> CheckPromote{"currentNetRoi >= +6.0% 且突破新 5% 阶梯档位?"}
    CheckPromote -- 是 (晋升新阶梯) --> LockTier["锁定更高档位 highestLadderTier (5%/10%/15%...)<br/>回落计数器 retraceCount 重置为 0"]
    LockTier --> CheckGapDown

    CheckPromote -- 否 --> CheckLocked{"是否已激活阶梯锁盈? (highestLadderTier >= 5%)"}
    CheckLocked -- 否 --> CheckHighBreakeven{"峰值 peakPnlPct >= +5.5%?"}

    %% 高阶保本区：+5.5% 激活锁 +4.0%，急跌 < +2.5% 直接强平
    CheckHighBreakeven -- 是 (高阶保本锁 4%) --> CheckHighBeGap{"急跌强平检测:<br/>currentNetRoi < +2.5% ?"}
    CheckHighBeGap -- 是 (1 次直平) --> ExecTpBe["执行市价保本/止盈平仓"] --> CoolDownTP["币种冷却 15 分钟"] --> ResetScanTP["策略状态重置为 SCANNING，持仓更新为 CLOSED"] --> EndTick
    CheckHighBeGap -- 否 --> CheckHighBeDrop{"currentNetRoi < +4.0% 高阶保本线?"}
    CheckHighBeDrop -- 是 --> AddBeCount["保本回落计数 +1<br/>(高阶触发 BREAKEVEN_HIGH_PROTECT_CLOSE / 初级触发 BREAKEVEN_PROTECT_CLOSE)"]
    CheckHighBeDrop -- 否 --> ResetBeCount["回落计数归零"] --> DynamicExitCheck

    %% 初级保本区：+4.0%~+5.5% 激活锁 +0.5%，急跌 < 0.0% 直接强平
    CheckHighBreakeven -- 否 --> CheckBreakeven{"峰值 peakPnlPct >= +4.0%?"}
    CheckBreakeven -- 是 (初级保本锁 0.5%) --> CheckLowBeGap{"急跌强平检测:<br/>currentNetRoi < 0.0% ?"}
    CheckLowBeGap -- 是 (1 次直平) --> ExecTpBe
    CheckLowBeGap -- 否 --> CheckBeDrop{"currentNetRoi < +0.5% 初级保本线?"}
    CheckBeDrop -- 是 --> AddBeCount
    CheckBeDrop -- 否 --> ResetBeCount
    CheckBreakeven -- 否 --> DynamicExitCheck

    AddBeCount --> BeTrigger{"连续跌破达到 2 次?"}
    BeTrigger -- 是 --> ExecTpBe
    BeTrigger -- 否 --> DynamicExitCheck

    %% 阶梯锁盈区：急跌 2% 直平，温和跌破连续 5 次平仓
    CheckLocked -- 是 --> CheckGapDown{"极端跳空检测:<br/>currentNetRoi < trailingFloor - 2% ?"}
    CheckGapDown -- 是 (1 次直平) --> ExecTpBe
    CheckGapDown -- 否 --> CheckRetrace{"currentNetRoi < trailingFloor ?"}
    CheckRetrace -- 否 --> ResetLadderCount["回落计数归零，维持 PROFIT_LADDER_LOCKED"] --> DynamicExitCheck
    CheckRetrace -- 是 --> AddLadderCount["回落计数 +1 (连续 5 次触发 LADDER_TAKE_PROFIT)"]
    AddLadderCount --> LadderTrigger{"达到 5 次?"}
    LadderTrigger -- 是 --> ExecTpBe
    LadderTrigger -- 否 --> DynamicExitCheck

    %% 第三道防线：持仓期动态退出巡检
    DynamicExitCheck{"持仓 >= 60m 且距上次复核 >= 15m?<br/>(结构周期反转 或 持仓>=4h久滞亏损)"}
    DynamicExitCheck -- 否 --> SaveDb["持久化持仓状态到数据库"] --> EndTick
    DynamicExitCheck -- 是 --> CallExitLlm["调用 evaluatePositionExit 大模型复核"]
    CallExitLlm --> CheckExitClose{"输出 CLOSE 且置信度 >= 75%?"}
    CheckExitClose -- 否 --> SaveDb
    CheckExitClose -- 是 --> ExecAiExit["执行市价提前离场 (AI_DYNAMIC_EXIT)<br/>币种冷却 30 分钟"] --> ResetScanTP
```

### 2. 止盈止损机制核心规则说明

#### (1) 纯代码 ATR 动态止损与 -10% 净值硬止损底线
* **源码位置**：[HardStopLossRule.java](bit-mq-backend/src/main/java/com/bitmq/strategy/rule/HardStopLossRule.java#L20-L157)
* **规则说明**：
  * 开仓时纯代码根据结构周期（优先 `1h`）`2.0 × ATR` 计算合理价格止损距离（`1.2% ~ 4.5%`），与配置的硬止损上限（`-10%`）取严，并同步下发至交易所条件单；
  * 盯盘期间同时校验净收益率底线与止损触发价线，发生滑点或未同步交易所条件单时由代码执行市价全平（`STOP_LOSS_ATR_OR_10PCT`）；
  * **冷静期保护**：止损平仓后该币种强制冷却 **`60 分钟`**，同步对账发现交易所止损触发时同样冷却 `60 分钟`，见 [LivePositionSyncService.java](bit-mq-backend/src/main/java/com/bitmq/strategy/service/LivePositionSyncService.java#L400-L404)。

#### (2) 两级移动保本 (+4% / +5.5%) 与 +6% 平滑阶梯保盈
* **源码位置**：[LadderRetraceProfitRule.java](bit-mq-backend/src/main/java/com/bitmq/strategy/rule/LadderRetraceProfitRule.java#L14-L153) 与 [QuantStrategyEngine.java](bit-mq-backend/src/main/java/com/bitmq/strategy/engine/QuantStrategyEngine.java#L319-L337)
* **快照防重计数**：引擎在调用规则前先校验持仓快照时间戳（`getLastSnapshotFetchedAtMs`），避免 `1.2s` 缓存期内对同一价格快照重复累加回落次数。
* **初级移动保本 (`+4.0%` $\rightarrow$ `+0.5%`，急跌 `0.0%` 直平)**：当持仓峰值净收益率达到 **`+4.0% ~ +5.5%`** 且尚未进入阶梯区时，激活 `+0.5%` 保本底线（覆盖双边手续费）。若温和回落跌破 `+0.5%` 连续 **`2` 次** 触发 `BREAKEVEN_PROTECT_CLOSE`；若单次急跌直接跌破 **`0.0%`**，不再等待确认，立即触发 `BREAKEVEN_GAP_DOWN_FORCE_CLOSE` 强平。
* **高阶移动保本 (`+5.5%` $\rightarrow$ `+4.0%`，急跌 `+2.5%` 直平)**：当峰值净收益率达到 **`+5.5%`** 时，保本锁盈底线抬升至 **`+4.0%`**。若回落至 `[+2.5%, +4.0%)` 区间连续 **`2` 次** 确认，触发 `BREAKEVEN_HIGH_PROTECT_CLOSE` 锁住利润；若遇快速下杀跌破 **`+2.5%`**，立即 1 次触发 `BREAKEVEN_HIGH_GAP_DOWN_FORCE_CLOSE` 强平，防止从高盈利直接跌穿止损线。
* **阶梯锁盈 (`+6.0%` 起步，每 `5%` 晋级)**：
  * 净收益率达到 **`+6.0%`** 激活第一档（锁定 `5%` 档），随后按 `10% / 15% / 20%...` 晋级；
  * 动态保护线 `trailingFloor = max(highestTier - 1%, peakRoi × 60%)`；
  * 连续 **`5` 次**跌破 `trailingFloor` 触发 `LADDER_TAKE_PROFIT` 平仓（若净值重回保护线之上则重置计数，防止毛刺误洗出）；单次闪崩跌破 `trailingFloor - 2%`（例如 5% 档位跌破 `+2.0%`）时立即 1 次触发 `LADDER_GAP_DOWN_FORCE_TP` 强平。
* **止盈/保本冷静期**：平仓后冷却 **`15 分钟`**。

#### (3) 持仓期动态离场巡检 (AI Exit Reviewer)
* **源码位置**：[QuantStrategyEngine.java](bit-mq-backend/src/main/java/com/bitmq/strategy/engine/QuantStrategyEngine.java#L381-L443) 与 [QuantBrainService.java](bit-mq-backend/src/main/java/com/bitmq/brain/service/QuantBrainService.java#L405-L489)
* **触发机制**：持仓满 `15 分钟` 后每隔 `15 分钟` 检查一次，仅当出现**结构周期方向反转**（多单跌破结构周期 `EMA20` 且 `MACD Hist < 0`，或空单反穿）或**持仓超 4 小时从未浮盈达 2% 且当前浮亏 `< -1.5%`** 时，触发大模型退出复核；若返回 `CLOSE` 且置信度 `>= 75%`（双模型需同时共识 `CLOSE`），立即执行 `AI_DYNAMIC_EXIT` 提前止损/保盈，并进入 **`30 分钟`** 冷却。

---

## 三、 手续费与资金费率全流程核算体系

为保证系统与交易所账面（钱包余额与强平线）**100% 账实一致**，系统内置了 [PositionPnLCalculator.java](bit-mq-backend/src/main/java/com/bitmq/strategy/calculator/PositionPnLCalculator.java) 统一核算引擎：

1. **交易手续费 (Taker 0.05%)**：
   * **开仓手续费**：开仓时按 $\text{成交均价} \times \text{数量} \times 0.05\%$ 计算，记录入 `t_trading_position.open_fee` 并从账户余额扣除；
   * **预估平仓手续费**：盯盘期间按最新标记价动态预估平仓摩擦成本；
   * **实际平仓手续费**：平仓成交时确认，开平双边总手续费记入 `t_trade_order.fee`。
2. **资金费率结算 (Funding Fee)**：
   * 永续合约每 8 小时周期（UTC 00:00, 08:00, 16:00）自动对活动持仓执行资金费核算；
   * 多头在正资金费率下扣款，空头获得补贴；累计值记入 `t_trading_position.accumulated_funding_fee`。
3. **真实净收益核算公式**：
   $$\text{净收益 (Net PnL)} = \text{买卖价差毛盈亏} - \text{开仓手续费} - \text{预估平仓手续费} - \text{累计资金费用}$$
   $$\text{净收益率 (Net ROI)} = \frac{\text{净收益}}{\text{占用保证金 (marginAmount)}}$$
4. **财务流水与闭环对账**：
   * 平仓时将订单的毛盈亏 `realized_pnl` 与扣除手续费、资金费后的最终净到手利润 `net_realized_pnl`、净收益率 `net_realized_pnl_pct` 同时落库，彻底消除历史统计与交易所实际资金流水的不一致。
