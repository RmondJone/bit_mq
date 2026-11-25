# BitQuant 量化交易系统 - 核心业务与风控机制文档

本文档详细说明了系统的两大核心闭环流程：**开仓决策全流程** 与 **持仓监控及止盈止损全流程**。

---

## 一、 开仓决策核心流程

### 1. 开仓决策流程图

```mermaid
flowchart TD
    Start(["定时调度 strategyTickLoop (每秒轮询)"]) --> CheckRunning{"策略状态是否为 RUNNING?"}

    CheckRunning -- 否 --> EndLoop(["结束本轮轮询"])
    CheckRunning -- 是 --> CheckHoldingCount{"活动持仓数量 < 最大允许持仓数 maxActivePositions (默认2)?"}

    CheckHoldingCount -- 否 (仓位已满) --> MonitorAllPos["全量监控当前持仓 (浮盈盯盘 / 止盈止损)"] --> EndLoop
    CheckHoldingCount -- 是 (存在空闲槽位) --> ReadTf["读取策略配置 K 线周期组合 klineTimeframes<br/>(支持 1m/5m/15m/1h/4h/1d 多选，默认 15m,1h,4h)"]

    ReadTf --> ScanCandidate["扫描候选币种列表 (targetSymbols)"]
    ScanCandidate --> FilterExcluded["过滤不支持交易对、已持仓币种 (holdingSymbols)<br/>与冷却期币种 (止损15m / 止盈10m / 观望60s)"]
    FilterExcluded --> CheckAvailableCoins{"是否有可开仓的目标候选币?"}
    CheckAvailableCoins -- 否 --> EndLoop

    CheckAvailableCoins -- 是 --> FetchRealKline["按所选多周期拉取交易所真实历史 K 线 (240根/周期)<br/>结合实时 WebSocket Ticker 同步活跃 Bar 与资金费率"]
    FetchRealKline --> CalcMtfScore["多周期联合动量打分 (大周期加权 + EMA/RSI/MACD/量比共振)<br/>选出最优多头或空头候选币种"]
    CalcMtfScore --> CheckThrottle{"距离上次 LLM 研判是否达到动态节流阈值?<br/>(按最小周期: 1m→15s, 5m→20s, 15m→30s, 1h→45s, 4h+→60s)"}
    CheckThrottle -- 否 --> EndLoop

    CheckThrottle -- 是 --> BuildTopDownPrompt["构建自上而下 (Top-Down) 多周期 Prompt:<br/>按大周期→中周期→小周期排序，注入精确指标 + 近期紧凑 OHLCV 序列<br/>(区分已收盘 / 进行中未收盘状态) + ATR 波动率占比"]
    BuildTopDownPrompt --> EvalBrain["调用大模型大脑 QuantBrainService.evaluateSymbol"]
    EvalBrain --> ModelCount{"配置的大模型数量?"}

    %% 单模型模式
    ModelCount -- 单模型 --> SingleLLM["单模型执行 Top-Down 多周期推演<br/>(无 Key 或异常时降级至多周期本地量化引擎)"]
    SingleLLM --> SingleConfidence{"模型置信度 >= 75% 且 方向为 BUY_LONG 或 SELL_SHORT?"}
    SingleConfidence -- 否 --> HoldSingle["降级为 HOLD 并加入 60s 冷却"] --> EndLoop

    %% 双模型交叉验证
    ModelCount -- 双模型 --> DualLLM["Model A 与 Model B 双模型独立推演"]
    DualLLM --> CheckDirection{"两模型方向是否完全一致? (同为 BUY_LONG 或同为 SELL_SHORT)"}
    CheckDirection -- 否 (分歧) --> HoldDualDiff["降级为 HOLD (双模型分歧拦截，冷却 60s)"] --> EndLoop

    CheckDirection -- 是 (共识) --> CheckDualConf{"双模型置信度各自 >= 75% 且 平均置信度 >= 75%?"}
    CheckDualConf -- 否 --> HoldDualConf["降级为 HOLD (置信度门禁拦截，冷却 60s)"] --> EndLoop

    %% 风控守卫
    SingleConfidence -- 是 --> RiskGuard{"黑天鹅风控守卫 (BlackSwanRiskGuard):<br/>点差 <= 0.3%, 杠杆 1x~10x, 价格有效"}
    CheckDualConf -- 是 --> RiskGuard

    RiskGuard -- 不通过 --> InterceptRisk["黑天鹅风控拦截 (降级 HOLD 并记录告警)"] --> EndLoop

    %% 资金预算与槽位均分仓控
    RiskGuard -- 通过 --> CalcSafetyBuffer["核算风控安全垫与可投预算:<br/>safetyBuffer = max(可用余额 * 15%, 5 USDT)<br/>investableBudget = 可用余额 - safetyBuffer"]

    CalcSafetyBuffer --> CheckBudget{"investableBudget >= 单仓最低要求 minMarginAmount (默认 10 USDT)?"}
    CheckBudget -- 否 --> InterceptBudget["可用预算不足单仓最低门槛，暂不开新仓"] --> EndLoop

    CheckBudget -- 是 --> CalcSlotMargin["动态槽位均分计算:<br/>remainingSlots = maxActivePositions - 当前活动持仓数<br/>rawSlotMargin = investableBudget / remainingSlots<br/>marginToUse = max(rawSlotMargin, minMarginAmount)<br/>总名义开仓价值 = marginToUse * leverage"]

    CalcSlotMargin --> SyncLev["同步保证金模式与杠杆到交易所并提交市价单 (MARKET)"]
    SyncLev --> OrderSuccess{"下单是否成功?"}
    OrderSuccess -- 否 --> RecordFail["记录失败日志，进入冷却 (2m / 不支持合约 10m)"] --> EndLoop
    OrderSuccess -- 是 --> InsertPosition["拉取真实成交快照，写入 TradingPosition (OPEN) 与成交记录"]
    InsertPosition --> SwitchState["策略状态切换为持仓监控 (MONITORING_NORMAL)"] --> EndLoop
```

### 2. 开仓节点核心说明
1. **多持仓并发与槽位管理**：系统支持并发多币种持仓，默认最大 **2 个仓位**（用户可在前端自由调整为 1~5 仓）。存在空闲槽位时系统才轮巡扫描新币种；已持仓币种（`holdingSymbols`）严格排他，绝不重复加仓，见 [QuantStrategyEngine.java](bit-mq-backend/src/main/java/com/bitmq/strategy/engine/QuantStrategyEngine.java#L214-L224)。
2. **多周期真实 K 线与自上而下 (Top-Down) 联合研判**：
   * 支持用户在策略面板多选喂给大模型的 K 线周期组合（`1m / 5m / 15m / 1h / 4h / 1d`，默认 **`15m, 1h, 4h`**，最多选 4 个），见 [KlineTimeframe.java](bit-mq-backend/src/main/java/com/bitmq/market/model/KlineTimeframe.java)；
   * 后端按周期从交易所拉取最近 **240 根真实历史 K 线** 计算 `EMA(20/50/200)`、`RSI(14)`、`MACD`、`ATR(14)`、布林带、量比与近期高低区间，并配合实时 WebSocket Ticker 刷新最新未收盘 K 线，见 [MarketDataService.java](bit-mq-backend/src/main/java/com/bitmq/market/service/MarketDataService.java)；
   * 喂给 LLM 时按**从大周期到小周期**排列（大周期定方向 → 中周期看结构 → 小周期找入场与防追高），同时提供精确计算指标与近期紧凑 OHLCV 序列（明确区分 `已收盘` 与 `进行中未收盘`），见 [QuantPromptBuilder.java](bit-mq-backend/src/main/java/com/bitmq/brain/prompt/QuantPromptBuilder.java)。
3. **多周期候选币优选、动态节流与冷却**：结合各启用周期的加权多空动能与共振加成筛选最优标的，并依据最小选中周期动态控制 LLM 调用节流间隔（`1m→15s`、`5m→20s`、`15m→30s`、`1h→45s`、`4h/1d→60s`）；自动跳过处于冷却期的币种（止损冷却 15 分钟、止盈冷却 10 分钟、观望/拦截冷却 60 秒），见 [CandidateCoinScanner.java](bit-mq-backend/src/main/java/com/bitmq/strategy/scanner/CandidateCoinScanner.java)。
4. **大模型 $\ge 75\%$ 置信度红线**：
   * **单模型模式**：置信度必须 $\ge 75\%$，且方向为 `BUY_LONG` 或 `SELL_SHORT`，否则自动降级为 `HOLD`。
   * **双模型模式**：两模型方向必须 100% 一致（共识），且各自及平均置信度均需 $\ge 75\%$，见 [QuantBrainService.java](bit-mq-backend/src/main/java/com/bitmq/brain/service/QuantBrainService.java#L110-L304)。
5. **黑天鹅风控守卫**：买卖点差率 $> 0.3\%$、杠杆违规（超出 `1x~10x`）或价格异常时熔断拦截，见 [BlackSwanRiskGuard.java](bit-mq-backend/src/main/java/com/bitmq/strategy/risk/BlackSwanRiskGuard.java#L17-L38)。
6. **动态槽位资金分配与 15% 安全垫（小资金自适应）**：
   * 彻底告别原 100U 硬编码门槛；
   * 系统自动扣除 **$15\%$ 或最低 $5\text{ USDT}$** 作为安全缓冲垫，应对逐仓开平仓 Taker 手续费、资金费率和滑点；
   * 剩余预算由可用槽位均分，单仓最低保证不低于 `minMarginAmount`（默认 $10\text{ USDT}$），保证小资金（如 20U~50U）用户亦能顺畅开仓并拥有良好盈亏感知；
   * 若账户资金不足以支撑所设单仓底限，前后端均提供实时阻断防护，见 [QuantStrategyEngine.java](bit-mq-backend/src/main/java/com/bitmq/strategy/engine/QuantStrategyEngine.java#L399-L450)。

---

## 二、 持仓监控与止盈止损全流程

当系统存在 `OPEN` 状态的活动持仓时，每秒轮询触发 `monitorActivePosition` 进入盯盘风控闭环。系统包含 **-10% 刚性净值硬止损** 与 **动态阶梯保盈净值回撤止盈** 双重防护，基于 `PositionPnLCalculator` 实时扣除双边手续费与累计资金费。

### 1. 止盈止损流转流程图

```mermaid
flowchart TD
    Tick(["定时调度 tick (发现 activePosition 存在)"]) --> FetchPrice["获取最新价格与资金费率，由 PositionPnLCalculator 计算毛利、双边手续费、累计资金费与真实净收益率 (currentNetRoi)"]
    FetchPrice --> CheckFundingCycle{"是否距上次资金费结算达到 8 小时周期?"}
    CheckFundingCycle -- 是 --> SettleFunding["执行资金费周期累计结算 (多头/空头对冲)<br/>更新 position.accumulatedFundingFee"] --> UpdatePeak
    CheckFundingCycle -- 否 --> UpdatePeak["更新持仓峰值净收益率 peakPnlPct"]
    
    %% 第一道防线：硬止损
    UpdatePeak --> CheckHardStop{"检查净值硬止损 HardStopLossRule: currentNetRoi <= -10.0% ?"}
    
    CheckHardStop -- 是 (触发止损) --> ExecStopLoss["立即执行市价平仓 (STOP_LOSS_10PCT)"]
    ExecStopLoss --> CoolDownSL["币种加入冷却观察池: 冷却 15 分钟"]
    CoolDownSL --> ResetScanSL["策略状态重置为 SCANNING，持仓更新为 CLOSED"]
    ResetScanSL --> EndTick(["结束本轮轮询"])
    
    %% 第二道防线：阶梯移动保盈
    CheckHardStop -- 否 --> EvalLadder["阶梯移动保盈评估 LadderRetraceProfitRule.evaluate (传入 currentNetRoi)"]
    
    EvalLadder --> CheckPromote{"真实净收益率 currentNetRoi 是否突破新阶梯档位? (如达到 10%, 20%, 30%...)"}
    CheckPromote -- 是 (晋升新阶梯) --> LockTier["锁定更高档位 highestLadderTier (例如 20% 档)<br/>回落计数器 retraceCount 重置为 0"]
    LockTier --> CheckGapDown
    
    CheckPromote -- 否 --> CheckLocked{"是否已锁定过有效阶梯? (highestLadderTier >= 10%)"}
    CheckLocked -- 否 (未曾达到10%) --> KeepNormal["维持正常持仓监控 (MONITORING_NORMAL)"] --> SaveDb["持久化更新持仓盈亏状态到数据库"] --> EndTick
    
    CheckLocked -- 是 --> CheckGapDown{"极端下杀跳空检测: currentNetRoi < highestLadderTier - 10% ?"}
    
    %% 极端跳空保护
    CheckGapDown -- 是 (极端跳空) --> ExecGapClose["触发极端下杀强平 (LADDER_GAP_DOWN_FORCE_TP)<br/>无需等待二次确认，立即市价平仓"]
    ExecGapClose --> CoolDownTP["币种加入冷却观察池: 冷却 10 分钟"]
    CoolDownTP --> ResetScanTP["策略状态重置为 SCANNING，持仓更新为 CLOSED"]
    ResetScanTP --> EndTick
    
    %% 正常阶梯回落检测
    CheckGapDown -- 否 --> CheckRetrace{"净收益率是否跌破已锁定的最高档位? (currentNetRoi < highestLadderTier)"}
    CheckRetrace -- 否 (仍在阶梯之上) --> KeepLadder["维持阶梯锁盈状态 (PROFIT_LADDER_LOCKED)"] --> SaveDb
    
    CheckRetrace -- 是 (发生回落) --> AddRetrace["回落计数累加: retraceCount = retraceCount + 1"]
    AddRetrace --> CheckCount{"连续回落次数 retraceCount >= 2 ?"}
    
    CheckCount -- 否 (第 1 次跌破) --> WarnRetrace["记录回落预警 (1/2 次)，给行情容错空间暂不平仓"] --> SaveDb
    CheckCount -- 是 (连续 2 次跌破) --> ExecLadderClose["触发阶梯保盈平仓 (LADDER_TAKE_PROFIT)<br/>锁定真实落袋利润，执行市价平仓"]
    ExecLadderClose --> CoolDownTP
```

---

### 2. 止盈止损机制核心规则说明

#### (1) 刚性硬止损 (-10% 净值熔断底线)
* **源码位置**：[HardStopLossRule.java](bit-mq-backend/src/main/java/com/bitmq/strategy/rule/HardStopLossRule.java#L12-L28)
* **执行条件**：当前持仓扣除双边手续费与资金费后的**真实净收益率（Net ROI）** $\le -10.0\%$。
* **执行动作**：
  * 无视任何大模型看多/看空研判，立即执行交易所市价单（`MARKET`）全平；
  * 平仓原因标记为 `STOP_LOSS_10PCT`；
  * **冷静期保护**：该币种被加入冷却池，**强制冷却 15 分钟**，避免单边暴跌中连续开单反复被摩擦。

#### (2) 阶梯保盈与动态回撤止盈 (Ladder Retrace Profit)
* **源码位置**：[LadderRetraceProfitRule.java](bit-mq-backend/src/main/java/com/bitmq/strategy/rule/LadderRetraceProfitRule.java#L12-L79)
* **阶梯步长 (Step)**：按 **$10\%$ 净收益率** 为一档阶梯（$10\% \to 20\% \to 30\% \to \dots$）。
* **晋级机制**：当扣除全部成本后的真实净收益率突破更高档位时，最高锁定阶梯 `highestLadderTier` 自动提升至相应档位，回落计数器 `retraceCount` 重置归零，让真正属于账户的利润奔跑。
* **回落容错与二次确认**：
  * **第 1 次跌破当前档位**：允许轻微回踩，仅记录警告日志，不立即平仓；
  * **连续 2 次跌破当前档位**：判定上涨动能衰竭，触发市价止盈平仓（`LADDER_TAKE_PROFIT`），锁定已锁定的阶梯净收益。
* **极端跳空单边下杀保护**：
  * 若行情瞬时暴跌直接跌破上一档（如从锁定 $20\%$ 阶梯瞬跌至低于 $10\%$），无需等待第 2 次确认，立即以 `LADDER_GAP_DOWN_FORCE_TP` 触发强制市价止盈，严防穿仓。
* **止盈冷静期**：触发止盈平仓后，该币种**冷却 10 分钟**，防范在假突破或冲高回落时过早重新追高。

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
