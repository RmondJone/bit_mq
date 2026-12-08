# BitQuant 量化交易系统 - 核心业务与风控机制文档

> ⚠️ **免责声明**
>
> 本项目及本文档仅用于技术学习与研究交流，**不构成任何投资建议或收益承诺**。加密货币合约交易具有极高风险，杠杆、插针、流动性不足与极端行情都可能导致本金全部损失，请勿投入无法承受损失的资金。
>
> 历史回测数据、策略参数、LLM 决策结果均不代表未来收益。因使用本系统、参考本文档或依据系统信号进行交易而产生的任何直接或间接损失，**均由使用者自行承担，作者不承担任何责任**。
>
> 使用前请确认你已充分理解杠杆、止损、强平与交易所规则，并在符合当地法律法规的前提下使用。

本文档详细说明了系统的两大核心闭环流程：**开仓决策全流程** 与 **持仓监控及止盈止损全流程**。

---

## 一、 开仓决策核心流程

### 1. 开仓决策流程图

```mermaid
flowchart TD
    Start(["定时调度 strategyTickLoop (每秒轮询)"]) --> CheckRunning{"策略状态是否为 RUNNING?"}

    CheckRunning -- 否 --> EndLoop(["结束本轮轮询"])
    CheckRunning -- 是 --> MonitorOpen["同步交易所真实持仓并全量监控现有持仓<br/>(面板硬止损 / +5% 起阶梯双轨止盈；已取消 +4% 提前保本)"]
    MonitorOpen --> CheckHoldingCount{"活动持仓数量 < 最大允许持仓数 maxActivePositions (默认2)?"}
    CheckHoldingCount -- 否 (仓位已满) --> EndLoop
    CheckHoldingCount -- 是 (存在空闲槽位) --> CheckGlobalInterval{"距上次成功开仓 >= 全局间隔 30秒?"}
    CheckGlobalInterval -- 否 --> EndLoop

    CheckGlobalInterval -- 是 --> ReadTf["读取策略配置 K 线周期组合 klineTimeframes<br/>(支持 1m/5m/15m/1h/4h/1d 多选，默认 15m,1h,4h)"]
    ReadTf --> ScanCandidate["扫描候选币种列表 (targetSymbols)"]
    ScanCandidate --> FilterExcluded["过滤不支持交易对、已持仓币种 (holdingSymbols)<br/>与冷却期币种 (止损60m / 止盈保本15m / 观望拦截60s)"]
    FilterExcluded --> CheckAvailableCoins{"是否有可开仓的目标候选币?"}
    CheckAvailableCoins -- 否 --> EndLoop

    CheckAvailableCoins -- 是 --> CheckThrottle{"距离上次 LLM 研判是否达到动态节流阈值?<br/>(1m→15s, 5m→20s, 15m→30s, 1h→45s, 4h+→60s)"}
    CheckThrottle -- 否 --> EndLoop

    CheckThrottle -- 是 --> CalcMtfScore["拉取多周期真实 K 线 (300根/周期) 并联合动量打分<br/>选出最优候选币种 (activeSymbol)"]
    CalcMtfScore --> BuildTopDownPrompt["构建自上而下 (Top-Down) 多周期 Prompt:<br/>严禁 CHOPPY 震荡追单与贴脸阻击位(<动态最小空间)开仓<br/>注入精确指标 + 近期紧凑 OHLCV + 跨周期关键价位"]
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
    HardGate{"代码层硬风控门禁 validateHardEntryRiskGates:<br/>1. 置信度 >= 80% (单模型及双模型均满足)<br/>2. BlackSwanRiskGuard 点差 <= 0.3% 且杠杆 1x~10x<br/>3. 非 CHOPPY / EXTREME_VOLATILE 震荡极端体制<br/>4. 非大周期明确主趋势逆势 & 非结构周期 RSI>72/<28 极值<br/>5. 开仓方向距最近 [强] 阻击位空间 >= max(0.5%, 止损价距×1.2)"}

    HardGate -- 不通过 --> InterceptHard["代码硬风控拦截 (强制降级 HOLD，冷却 60s)"] --> EndLoop
    %% 资金预算与槽位均分仓控 (保持不变)
    HardGate -- 通过 --> CalcSafetyBuffer["核算风控安全垫与可投预算:<br/>safetyBuffer = max(可用余额 * 15%, 5 USDT)<br/>investableBudget = 可用余额 - safetyBuffer"]
    CalcSafetyBuffer --> CheckBudget{"investableBudget >= 单仓最低要求 minMarginAmount (默认 10 USDT)?"}
    CheckBudget -- 否 --> InterceptBudget["可用预算不足单仓最低门槛，暂不开新仓"] --> EndLoop

    CheckBudget -- 是 --> CalcSlotMargin["动态槽位均分计算:<br/>remainingSlots = maxActivePositions - 当前活动持仓数<br/>rawSlotMargin = investableBudget / remainingSlots<br/>marginToUse = max(rawSlotMargin, minMarginAmount)"]
    CalcSlotMargin --> CalcAtrStop["面板硬止损与 ATR 安全杠杆:<br/>严格按面板保证金净亏损比例(默认5%)预扣双边手续费换算止损触发价<br/>ATR 仅用于反推安全杠杆上限，不再收紧止损"]

    CalcAtrStop --> SyncLev["同步保证金模式与杠杆到交易所并提交市价单 (MARKET + 附带止损条件单)"]
    SyncLev --> OrderSuccess{"下单是否成功?"}
    OrderSuccess -- 否 --> RecordFail["记录失败日志，进入冷却 (2m / 不支持合约 10m)"] --> EndLoop
    OrderSuccess -- 是 --> InsertPosition["拉取真实成交快照，写入 TradingPosition (OPEN) 与成交记录<br/>更新全局开仓时间戳 lastSuccessfulOpenTimeMs"]
    InsertPosition --> SwitchState["策略状态切换为持仓监控 (MONITORING_NORMAL)"] --> EndLoop
```

### 2. 开仓节点核心说明
1. **并发槽位管理与开仓节流**：
   * 支持多币种并发持仓（默认最大 `2` 仓，可在面板自由配置 `1~5` 仓，完全按面板设置的 `maxActivePositions` 执行不做同向数量限制），已持仓币种（`holdingSymbols`）严格排他不重复加仓；
   * **全局开仓冷却**：任意两笔开仓之间至少间隔 **`30 秒`**，防止同一秒并发触发冲突，见 [QuantStrategyEngine.java](bit-mq-backend/src/main/java/com/bitmq/strategy/engine/QuantStrategyEngine.java)。
2. **多周期真实 K 线与防追单 Top-Down 研判**：
   * 按配置周期（默认 `15m, 1h, 4h`）从交易所拉取最近 **300 根真实历史 K 线** 计算 `EMA(20/50/200)`、`RSI(14)`、`MACD`、`ATR(14)`、布林带、局部量比与跨周期 `[强]/[短]` 阻击位，见 [MarketDataService.java](bit-mq-backend/src/main/java/com/bitmq/market/service/MarketDataService.java#L366-L699) 与 [QuantPromptBuilder.java](bit-mq-backend/src/main/java/com/bitmq/brain/prompt/QuantPromptBuilder.java#L36-L86)；
   * 提示词严禁 `CHOPPY` 震荡市追单，取消旧版“放量突破豁免空间限制”漏洞，明确要求开仓方向距下一 `[强]` 阻击位空间 **`>= max(0.5%, 止损价距 × 1.2)`**（按最终杠杆动态计算），且拒绝中周期 `RSI > 72` 追高 / `RSI < 28` 地板追空。
3. **多周期选币、节流与分级冷却**：
   * 依据最小选中周期动态节流（`1m→15s`、`5m→20s`、`15m→30s`、`1h→45s`、`4h/1d→60s`）；
   * 分级冷却保护：**止损冷却 `60 分钟`**、**止盈/保本冷却 `15 分钟`**、**观望 `HOLD`/风控拦截冷却 `60 秒`**，见 [CandidateCoinScanner.java](bit-mq-backend/src/main/java/com/bitmq/strategy/scanner/CandidateCoinScanner.java)；
   * **资金费黑名单窗口**：UTC `00:00 / 08:00 / 16:00` 结算前 `30` 分钟内，若资金费率绝对值 `>= 0.01%` 且对开仓方向不利（做多遇正费率、做空遇负费率），代码门禁直接拦截开仓；
   * **连亏暂停**：连续 `3` 笔自动平仓亏损后暂停新开仓 `2 小时`，任意一笔盈利后计数清零；状态面板会显示「连亏暂停」或「连亏 N 笔」。
4. **代码层硬风控门禁（不轻信 LLM 主观打分）**：
   * 即使大模型给出 `>= 80%` 置信度，仍由 [QuantBrainService.java](bit-mq-backend/src/main/java/com/bitmq/brain/service/QuantBrainService.java#L496-L580) 的 `validateHardEntryRiskGates` 执行代码级硬校验：
     * 双模型模式需方向 100% 一致且各自与均值均 `>= 80%`；
     * `BlackSwanRiskGuard` 点差 `<= 0.3%`、杠杆 `1x~10x`；
     * `marketRegime` 为 `CHOPPY` 或 `EXTREME_VOLATILE` 直接拦截；
     * 大周期明确多/空排列时直接拦截逆势反向开单；
     * 结构周期 `RSI > 72` 拦截追多、`RSI < 28` 拦截追空；
     * 通过 `findNearestStrongObstacleDistancePct` 实算距最近 `[强]` 支撑/阻力距离 `< max(0.5%, 止损价距 × 1.2)` 直接拦截；下单前还会用最终杠杆再做一次空间二次校验。
5. **杠杆上限控制与面板驱动的硬止损（24 小时持续运行无日熔断阻断）**：
   * **杠杆双重约束**：面板配置的 `leverage` 作为最大杠杆上限（且系统风控封顶 `10x`），大模型给出的 `suggestedLeverage` 不可超过面板上限，同时受 [HardStopLossRule.java](bit-mq-backend/src/main/java/com/bitmq/strategy/rule/HardStopLossRule.java) 的 `resolveMaxSafeLeverageForAtr` 按 ATR 波动率二次收紧；
   * 止损严格按面板 `hardStopLossPct`（保证金净亏损，默认 `5%`）执行：`resolveExchangeStopLossPct` 预扣双边 Taker 手续费后换算为交易所止损触发价，**不再按 ATR 收紧止损**，确保面板设置 5% 就在净亏损 5% 附近触发；
   * 策略引擎不设单日净回撤熔断，保持 24 小时全天候扫描捕捉市场机会（仅在黑天鹅点差/杠杆异常、单币种分级冷却与连亏暂停期间跳过）；**连续 3 笔自动平仓亏损会暂停新开仓 2 小时**。
6. **动态槽位资金分配与 15% 安全垫**：
   * 自动扣除 **$15\%$ 或最低 $5\text{ USDT}$** 作为安全缓冲垫，剩余预算由可用槽位均分，单仓最低保证不低于 `minMarginAmount`（默认 `10 USDT`），见 [QuantStrategyEngine.java](bit-mq-backend/src/main/java/com/bitmq/strategy/engine/QuantStrategyEngine.java)。

---

## 二、 持仓监控与止盈止损全流程

当系统存在 `OPEN` 状态的活动持仓时，每秒轮询触发 `monitorActivePosition` 进入盯盘风控闭环，包含 **面板驱动的保证金净亏损硬止损** 与 **+5% 起阶梯双轨锁盈** 两道防线，基于 `PositionPnLCalculator` 实时扣除双边手续费与累计资金费。**净收益率低于 5% 时不做任何提前止盈；未到达面板止损线时，系统不会执行任何提前止损或 AI 动态离场。**

### 1. 止盈止损流转流程图

**（1）引擎每 tick 的止盈止损主流程**

```mermaid
flowchart TD
    Tick(["每 1s 轮询 OPEN 持仓"]) --> FetchPrice["获取最新价格与资金费率，<br/>PositionPnLCalculator 计算净收益率 currentNetRoi<br/>(毛利 - 双边手续费 - 累计资金费) / 保证金"]
    FetchPrice --> CheckFundingCycle{"是否已跨过 UTC 00/08/16 资金费结算点?"}
    CheckFundingCycle -- 是 --> SettleFunding["执行资金费周期结算<br/>更新 accumulatedFundingFee"] --> UpdatePeak
    CheckFundingCycle -- 否 --> UpdatePeak["更新峰值 peakPnlPct = max(历史峰值, currentNetRoi)"]

    %% 第一道防线：面板驱动的净亏损硬止损
    UpdatePeak --> CheckHardStop{"HardStopLossRule.shouldFallbackStopLoss:<br/>净亏损触及面板止损线?<br/>或标记价触及交易所止损价?"}
    CheckHardStop -- 是 --> StopRun1{"策略运行中?"}
    StopRun1 -- 否 --> ManualStopLoss([跳过自动止损，交还用户手动处理])
    StopRun1 -- 是 --> ExecStopLoss["市价平仓 STOP_LOSS_ATR_OR_10PCT<br/>币种冷却 60 分钟<br/>状态重置为 SCANNING"]

    %% 第二道防线：+5% 起阶梯双轨锁盈（已取消 +4% 提前保本）
    CheckHardStop -- 否 --> CheckFreshSnap{"同一快照已评估过?<br/>(1.2s 缓存去重，防止重复累加回落计数)"}
    CheckFreshSnap -- 是 --> SaveDb
    CheckFreshSnap -- 否 --> EvalLadder["LadderRetraceProfitRule.evaluate()"]

    EvalLadder --> ShouldClose{"shouldClose?"}
    ShouldClose -- 否 --> State["更新策略状态:<br/>有锁定 → PROFIT_LADDER_LOCKED<br/>无锁定 → MONITORING_NORMAL"]
    ShouldClose -- 是 --> StopRun2{"策略运行中?"}
    StopRun2 -- 否 --> ManualTakeProfit([跳过自动止盈，交还用户手动处理])
    StopRun2 -- 是 --> ExecTpBe["市价止盈/保本平仓<br/>币种冷却 15 分钟<br/>状态重置为 SCANNING"]

    State --> SaveDb["持久化持仓状态<br/>(highestLadderTier / retraceCount / peakPnlPct)"]
    SaveDb --> EndTick(["结束本轮轮询"])
    ExecStopLoss --> EndTick
    ExecTpBe --> EndTick
```

**（2）阶梯规则内部判定顺序（严格按优先级短路返回）**

```mermaid
flowchart TD
    In(["evaluate(position, currentNetRoi)"]) --> Init["读取并修正状态:<br/>highestTier（低于 5% 的旧档位归零）, confirmCount<br/>peakRoi = max(历史峰值, currentNetRoi)"]

    Init --> S1{"① current ≥ +5.0%?"}
    S1 -- 是 --> S1a["currentTier = floor(current / 5%) × 5%"]
    S1a --> S1b{"currentTier > highestTier?"}
    S1b -- 是 --> S1c["晋级: highestTier = currentTier<br/>confirmCount = 0"]
    S1b -- 否 --> S2
    S1c --> S2
    S1 -- 否 --> S2{"② highestTier ≥ 5%?<br/>(是否已进入阶梯锁盈区)"}

    S2 -- 否 --> Out2(["低于 5%：不做任何提前止盈<br/>仅由面板硬止损兜底"])

    S2 -- 是 --> Floor["双轨止盈线:<br/>5% 档: max(5%, peakRoi - 2%)<br/>10%+ 档: max(档位 - 1%, peakRoi - 2%)"]

    Floor --> S3{"③ current < profitFloor?"}
    S3 -- 否 --> Reset["confirmCount = 0"] --> Out3([shouldClose = false])
    S3 -- 是 --> Add["confirmCount + 1"]
    Add --> S4{"④ confirmCount ≥ 5?"}
    S4 -- 是 --> C4["连续 5 个快照跌破 (约 8~10 秒)，市价止盈<br/>LADDER_TAKE_PROFIT_x"]
    C4 --> Out4([shouldClose = true])
    S4 -- 否 --> Out5([shouldClose = false<br/>保存确认计数])
```

**（3）关键阈值速查**

| 项目 | 当前值 | 说明 |
|---|---|---|
| 阶梯激活 | current ≥ **+5.0%** | 低于 5% 不做任何提前止盈 |
| 阶梯步长 | **5%** | 5 / 10 / 15 / 20… 档 |
| 双轨止盈线 | 5% 档：`max(5%, 峰值 - 2%)`；10%+ 档：`max(档位 - 1%, 峰值 - 2%)` | 5% 首档不减 1%，避免回到 4% |
| 跌破确认 | **连续 5 个快照**（约 8~10 秒） | 回到止盈线之上立即清零 |
| 止盈冷却 | **15 分钟** | 止损为 60 分钟 |
| 未达 +5% 阶梯 | 不做提前止盈 | 仅由面板硬止损兜底 |
| 已移除 | +5% 峰值 → 跌破 +4% 提前保本 | 避免赢单在 4% 附近被砍 |

**（4）数值算例**

历史峰值 14%、已锁 10% 档 → 止盈线 = `max(10% - 1%, 14% - 2%) = 12%`（峰值线生效）

| 当前净收益率 | 命中分支 | 结果 |
|---|---|---|
| 12.5% | ③ 不满足 | 确认计数保持 0 |
| 11.9% | ③ 满足 | 确认计数 1 → 不平仓 |
| 12.1% | ③ 不满足 | 回到线上，计数清零 |
| 11.9% 连续 4 个快照 | ③ 满足 | 确认计数 1 → 4 → 不平仓 |
| 11.8% | ③ 满足且计数达到 5 | `LADDER_TAKE_PROFIT_10PCT` 市价止盈 |
| 4.9% | ② highestTier=0（峰值 <5%） | 不做提前止盈，继续持有到硬止损或重新涨回 5% |

对照 1：峰值 14%、锁 10% 档 → 止盈线 = `max(9%, 12%) = 12%`（峰值线生效）。
对照 2：峰值 6%、锁 5% 档 → 止盈线 = `max(5%, 4%) = 5%`；不会在 4% 提前平仓，而是跌破 5% 并连续 5 个快照确认后才止盈。

### 2. 止盈止损机制核心规则说明

#### (1) 面板驱动的保证金净亏损硬止损（默认 -5%）
* **源码位置**：[HardStopLossRule.java](bit-mq-backend/src/main/java/com/bitmq/strategy/rule/HardStopLossRule.java)
* **规则说明**：
  * 开仓时严格按面板 `hardStopLossPct`（保证金净亏损，默认 `5%`）换算交易所止损触发价：`resolveExchangeStopLossPct` 先预扣双边 Taker 手续费（`0.10% × 杠杆` 的保证金口径），再按 `止损比例 / 杠杆` 折算为价格止损距，确保交易所条件单触发时净亏损贴近面板线；
  * **不再使用 ATR 收紧止损**，ATR 仅通过 `resolveMaxSafeLeverageForAtr` 反推安全杠杆上限；面板设置 5% 就只在净亏损 5% 附近退出；
  * 盯盘期间由 `shouldFallbackStopLoss` 统一判断：
    * **交易所止损已同步**：仅当净亏损超过面板线 + `0.3%` 缓冲仍未成交，或标记价真正触及/击穿交易所止损价时，才由代码市价兜底；
    * **交易所止损未同步**：净亏损达到面板线，或标记价触及止损价时，立即市价全平（`STOP_LOSS_ATR_OR_10PCT`）；
  * **冷静期保护**：止损平仓后该币种强制冷却 **`60 分钟`**，同步对账发现交易所止损触发时同样冷却 `60 分钟`，见 [LivePositionSyncService.java](bit-mq-backend/src/main/java/com/bitmq/strategy/service/LivePositionSyncService.java)。

#### (2) +5% 起阶梯双轨锁盈（已取消 +4% 提前保本）
* **源码位置**：[LadderRetraceProfitRule.java](bit-mq-backend/src/main/java/com/bitmq/strategy/rule/LadderRetraceProfitRule.java) 与 [QuantStrategyEngine.java](bit-mq-backend/src/main/java/com/bitmq/strategy/engine/QuantStrategyEngine.java)
* **快照防重计数**：引擎在调用规则前先校验持仓快照时间戳（`getLastSnapshotFetchedAtMs`），避免 `1.2s` 缓存期内对同一价格快照重复累加确认次数。
* **低于 5% 不提前止盈**：净收益率未达到 **`+5.0%`** 时，规则不做任何止盈/保本平仓，仅由面板硬止损兜底，避免把能走到 10% 的单子在 4% 附近砍掉。
* **阶梯双轨锁盈（`+5.0%` 起步，每 `5%` 晋级）**：
  * 净收益率达到 **`+5.0%`** 激活第一档（锁定 `5%` 档），随后按 `10% / 15% / 20%...` 晋级；
  * **双轨止盈线**：5% 首档为 `max(5%, peakRoi - 2%)`，不减去 1% 缓冲，避免回到 4%；10% 及以上档位为 `max(档位 - 1%, peakRoi - 2%)`；
  * **连续 `5` 个不同快照**（约 8~10 秒）跌破 `profitFloor` 触发 `LADDER_TAKE_PROFIT` 平仓；净收益率回到止盈线之上或晋级新阶梯时，确认计数立即清零；
  * 低于 `5%` 的残留档位（旧版本数据）不再生效。
* **止盈冷静期**：平仓后冷却 **`15 分钟`**。
* **已移除的旧逻辑**：原「峰值 `+5.0%` → 跌破 `+4.0%` 提前保本平仓」已于 2026-12-07 移除，阶梯激活阈值由 `+10%` 改为 `+5%`；原「峰值 `+4.0%` → 跌破 `+0.5%` 初级保本平仓」、「持仓期 AI 动态离场巡检（`AI_DYNAMIC_EXIT`）」「档位 - 1%/峰值 × 60% 动态线」「累计 3 次跌破」「跌破档位 2% 跳空强平」均已删除，未到达面板止损线不会提前砍仓。

### 3. 策略启停与自动托管边界

`StrategyConfig.status` 是系统是否托管仓位的**唯一开关**，行为边界如下：

| 策略状态 | 自动开仓 | 代码级止盈/止损 | 交易所止损条件单 | 仓位控制权 |
|---|---|---|---|---|
| `RUNNING` | ✅ 生效 | ✅ 每秒巡检 | ✅ 开仓时挂单、启动时重挂 | 系统托管 |
| `STOPPED` | ❌ 跳过 | ❌ 完全跳过 | ❌ 停止时立即撤销 | 用户手动管理 |

* **停止策略**：落库为 `STOPPED` 后立即调用各交易所网关撤销全部活动持仓的止损条件单（Binance/OKX 撤销条件单，Bybit 清除仓位自带止损），并清空本地 `exchangeSlSynced` 标记；即使撤单接口异常也不会阻断停止动作。停止期间系统不再向交易所提交任何委托，避免误删用户手动挂出的止损单。
* **启动策略**：恢复 `RUNNING` 后，按当前面板硬止损比例重新计算并重挂所有存量持仓的交易所止损条件单；重挂失败时由代码级止损兜底，不会让仓位失去保护。
* **停止期间**：修改硬止损配置只更新本地参考价，不向交易所提交任何委托；后台对账只同步持仓与订单流水，不产生任何自动平仓。
* **手动操作**：停止状态下仍可通过「手动平仓」按钮自行平掉任意仓位；一键急停（Kill Switch）不受影响。
* 前端在仍有活动持仓时点击停止，会二次确认并明确提示「自动止盈止损将被关闭，仓位需自行管理」。

---

## 三、 手续费与资金费率全流程核算体系

为保证系统与交易所账面（钱包余额与强平线）**100% 账实一致**，系统内置了 [PositionPnLCalculator.java](bit-mq-backend/src/main/java/com/bitmq/strategy/calculator/PositionPnLCalculator.java) 统一核算引擎：

1. **交易手续费 (Taker 0.05%)**：
   * **开仓手续费**：开仓时按 $\text{成交均价} \times \text{数量} \times 0.05\%$ 计算，记录入 `t_trading_position.open_fee` 并从账户余额扣除；
   * **预估平仓手续费**：盯盘期间按最新标记价动态预估平仓摩擦成本；
   * **实际平仓手续费**：平仓成交时确认，开平双边总手续费记入 `t_trade_order.fee`。
2. **资金费率结算 (Funding Fee)**：
   * 永续合约每 8 小时周期（UTC 00:00, 08:00, 16:00）自动对活动持仓执行资金费核算；结算点已对齐 UTC 边界，不再按“开仓时间 +8h”；
   * 多头在正资金费率下扣款，空头获得补贴；累计值记入 `t_trading_position.accumulated_funding_fee`；
   * 开仓前 30 分钟内若资金费率对开仓方向不利（做多正费率/做空负费率），代码门禁直接拦截；
   * 前端仪表盘「订单」页新增 **「成本与换手」** 面板，汇总手续费、资金费、净盈亏、手续费/毛、资金费/毛与净/毛。
3. **真实净收益核算公式**：
   $$\text{净收益 (Net PnL)} = \text{买卖价差毛盈亏} - \text{开仓手续费} - \text{预估平仓手续费} - \text{累计资金费用}$$
   $$\text{净收益率 (Net ROI)} = \frac{\text{净收益}}{\text{占用保证金 (marginAmount)}}$$
4. **财务流水与闭环对账**：
   * 平仓时将订单的毛盈亏 `realized_pnl` 与扣除手续费、资金费后的最终净到手利润 `net_realized_pnl`、净收益率 `net_realized_pnl_pct` 同时落库，彻底消除历史统计与交易所实际资金流水的不一致；
   * 交易所同步回来的 `pnlRatio` 属于**毛盈亏口径**（不扣手续费/资金费），系统仅将其用于毛收益率参考，净收益率统一按 `净盈亏 / 保证金` 计算，避免历史订单展示的收益率偏小、被误读为提前止损。
