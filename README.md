# BitQuant 量化交易系统 - 核心业务与风控机制文档

本文档详细说明了系统的两大核心闭环流程：**开仓决策全流程** 与 **持仓监控及止盈止损全流程**。

---

## 一、 开仓决策核心流程

### 1. 开仓决策流程图

```mermaid
flowchart TD
    Start(["定时调度 strategyTickLoop (每秒轮询)"]) --> CheckRunning{"策略状态是否为 RUNNING?"}
    
    CheckRunning -- 否 --> EndLoop(["结束本轮轮询"])
    CheckRunning -- 是 --> CheckPosition{"是否存在 OPEN 活动持仓?"}
    
    CheckPosition -- 是 --> MonitorPos["进入持仓监控流程 (浮盈监控 / 止盈止损)"]
    MonitorPos --> EndLoop
    
    CheckPosition -- 否 --> ScanCandidate["扫描候选币种列表 (targetSymbols)"]
    ScanCandidate --> FilterCooldown["过滤处于冷却期的币种 (止损冷却15分钟 / 止盈冷却10分钟)"]
    FilterCooldown --> CalcMomentum["技术指标动量打分 (EMA / RSI / MACD)，选取评分最高的目标币种"]
    
    CalcMomentum --> EvalBrain["调用大模型大脑 QuantBrainService.evaluateSymbol"]
    EvalBrain --> ModelCount{"配置的大模型数量?"}
    
    %% 单模型模式
    ModelCount -- 单模型 --> SingleLLM["单模型执行量化推演"]
    SingleLLM --> SingleConfidence{"模型置信度 >= 80% 且 方向为 BUY_LONG 或 SELL_SHORT?"}
    SingleConfidence -- 否 --> HoldSingle["降级为 HOLD (置信度门禁拦截)"] --> EndLoop
    
    %% 双模型交叉验证
    ModelCount -- 双模型 --> DualLLM["Model A 与 Model B 双模型推演"]
    DualLLM --> CheckDirection{"两模型方向是否完全一致? (同为 BUY_LONG 或同为 SELL_SHORT)"}
    CheckDirection -- 否 (分歧) --> HoldDualDiff["降级为 HOLD (双模型分歧拦截)"] --> EndLoop
    
    CheckDirection -- 是 (共识) --> CheckDualConf{"双模型置信度各自 >= 80% 且 平均置信度 >= 80%?"}
    CheckDualConf -- 否 --> HoldDualConf["降级为 HOLD (置信度门禁拦截)"] --> EndLoop
    
    %% 风控守卫
    SingleConfidence -- 是 --> RiskGuard{"黑天鹅风控守卫 (BlackSwanRiskGuard): 点差 <= 0.3%, 杠杆 1x~10x, 价格有效"}
    CheckDualConf -- 是 --> RiskGuard
    
    RiskGuard -- 不通过 --> InterceptRisk["黑天鹅风控拦截 (记录告警日志)"] --> EndLoop
    
    %% 资金校验与开仓执行
    RiskGuard -- 通过 --> CheckBalance{"账户可用资金 >= 100 USDT?"}
    CheckBalance -- 否 --> InterceptBalance["资金不足告警，暂不开仓"] --> EndLoop
    
    CheckBalance -- 是 --> CalcPosition["资金仓控计算: 保证金 = 可用资金 * 10%, 按建议杠杆计算数量"]
    CalcPosition --> PlaceOrder["向交易所网关提交市价委托单 (MARKET)"]
    PlaceOrder --> OrderSuccess{"下单是否成功?"}
    OrderSuccess -- 否 --> RecordFail["记录失败日志"] --> EndLoop
    OrderSuccess -- 是 --> InsertPosition["数据库写入 TradingPosition (OPEN) 与成交记录"]
    InsertPosition --> SwitchState["策略状态切换为持仓监控"] --> EndLoop
```

### 2. 开仓节点核心说明
1. **单持仓排他防护**：系统遵循同一时刻最多持有一笔活动持仓原则。存在 `OPEN` 持仓时，系统全力监控现有持仓，绝不开启新仓，见 [QuantStrategyEngine.java](bit-mq-backend/src/main/java/com/bitmq/strategy/engine/QuantStrategyEngine.java#L109-L121)。
2. **候选币优选与冷却**：结合 EMA / RSI / MACD 动量加权评分优选标的，并自动跳过处于冷却期的币种（止损冷却 15 分钟、止盈冷却 10 分钟），见 [CandidateCoinScanner.java](bit-mq-backend/src/main/java/com/bitmq/strategy/scanner/CandidateCoinScanner.java#L37-L65)。
3. **大模型 $\ge 80\%$ 置信度红线**：
   * **单模型模式**：置信度必须 $\ge 80\%$，否则降级为 `HOLD`。
   * **双模型模式**：两模型方向必须 100% 一致（共识），且各自及平均置信度均需 $\ge 80\%$，见 [QuantBrainService.java](bit-mq-backend/src/main/java/com/bitmq/brain/service/QuantBrainService.java#L141-L260)。
4. **黑天鹅风控守卫**：买卖点差率 $> 0.3\%$、杠杆违规或价格异常时熔断拦截，见 [BlackSwanRiskGuard.java](bit-mq-backend/src/main/java/com/bitmq/strategy/risk/BlackSwanRiskGuard.java#L17-L38)。
5. **资金仓控**：账户可用资金 $\ge 100\text{ USDT}$，单笔占用 $10\%$ 保证金市价开仓，见 [QuantStrategyEngine.java](bit-mq-backend/src/main/java/com/bitmq/strategy/engine/QuantStrategyEngine.java#L198-L250)。

---

## 二、 持仓监控与止盈止损全流程

当系统存在 `OPEN` 状态的活动持仓时，每秒轮询触发 `monitorActivePosition` 进入盯盘风控闭环。系统包含 **-10% 刚性硬止损** 与 **动态阶梯保盈回撤止盈** 双重防护。

### 1. 止盈止损流转流程图

```mermaid
flowchart TD
    Tick(["定时调度 tick (发现 activePosition 存在)"]) --> FetchPrice["获取最新标记价格 MarkPrice 并计算未实现盈亏与收益率 (currentRoi)"]
    FetchPrice --> UpdatePeak["更新持仓峰值收益率 peakPnlPct"]
    
    %% 第一道防线：硬止损
    UpdatePeak --> CheckHardStop{"检查硬止损 HardStopLossRule: currentRoi <= -10.0% ?"}
    
    CheckHardStop -- 是 (触发止损) --> ExecStopLoss["立即执行市价平仓 (STOP_LOSS_10PCT)"]
    ExecStopLoss --> CoolDownSL["币种加入冷却观察池: 冷却 15 分钟"]
    CoolDownSL --> ResetScanSL["策略状态重置为 SCANNING，持仓更新为 CLOSED"]
    ResetScanSL --> EndTick(["结束本轮轮询"])
    
    %% 第二道防线：阶梯移动保盈
    CheckHardStop -- 否 --> EvalLadder["阶梯移动保盈评估 LadderRetraceProfitRule.evaluate"]
    
    EvalLadder --> CheckPromote{"当前收益率 currentRoi 是否突破新阶梯档位? (如达到 10%, 20%, 30%...)"}
    CheckPromote -- 是 (晋升新阶梯) --> LockTier["锁定更高档位 highestLadderTier (例如 20% 档)<br/>回落计数器 retraceCount 重置为 0"]
    LockTier --> CheckGapDown
    
    CheckPromote -- 否 --> CheckLocked{"是否已锁定过有效阶梯? (highestLadderTier >= 10%)"}
    CheckLocked -- 否 (未曾达到10%) --> KeepNormal["维持正常持仓监控 (MONITORING_NORMAL)"] --> SaveDb["持久化更新持仓盈亏状态到数据库"] --> EndTick
    
    CheckLocked -- 是 --> CheckGapDown{"极端下杀跳空检测: currentRoi < highestLadderTier - 10% ?"}
    
    %% 极端跳空保护
    CheckGapDown -- 是 (极端跳空) --> ExecGapClose["触发极端下杀强平 (LADDER_GAP_DOWN_FORCE_TP)<br/>无需等待二次确认，立即市价平仓"]
    ExecGapClose --> CoolDownTP["币种加入冷却观察池: 冷却 10 分钟"]
    CoolDownTP --> ResetScanTP["策略状态重置为 SCANNING，持仓更新为 CLOSED"]
    ResetScanTP --> EndTick
    
    %% 正常阶梯回落检测
    CheckGapDown -- 否 --> CheckRetrace{"收益率是否跌破已锁定的最高档位? (currentRoi < highestLadderTier)"}
    CheckRetrace -- 否 (仍在阶梯之上) --> KeepLadder["维持阶梯锁盈状态 (PROFIT_LADDER_LOCKED)"] --> SaveDb
    
    CheckRetrace -- 是 (发生回落) --> AddRetrace["回落计数累加: retraceCount = retraceCount + 1"]
    AddRetrace --> CheckCount{"连续回落次数 retraceCount >= 2 ?"}
    
    CheckCount -- 否 (第 1 次跌破) --> WarnRetrace["记录回落预警 (1/2 次)，给行情容错空间暂不平仓"] --> SaveDb
    CheckCount -- 是 (连续 2 次跌破) --> ExecLadderClose["触发阶梯保盈平仓 (LADDER_TAKE_PROFIT)<br/>锁定锁定档位利润，执行市价平仓"]
    ExecLadderClose --> CoolDownTP
```

---

### 2. 止盈止损机制核心规则说明

#### (1) 刚性硬止损 (-10% 熔断底线)
* **源码位置**：[HardStopLossRule.java](bit-mq-backend/src/main/java/com/bitmq/strategy/rule/HardStopLossRule.java#L12-L28)
* **执行条件**：当前持仓的实际收益率（ROE）$\le -10.0\%$。
* **执行动作**：
  * 无视任何大模型看多/看空研判，立即执行交易所市价单（`MARKET`）全平；
  * 平仓原因标记为 `STOP_LOSS_10PCT`；
  * **冷静期保护**：该币种被加入冷却池，**强制冷却 15 分钟**，避免单边暴跌中连续开单反复被摩擦。

#### (2) 阶梯保盈与动态回撤止盈 (Ladder Retrace Profit)
* **源码位置**：[LadderRetraceProfitRule.java](bit-mq-backend/src/main/java/com/bitmq/strategy/rule/LadderRetraceProfitRule.java#L12-L79)
* **阶梯步长 (Step)**：按 **$10\%$ 收益率** 为一档阶梯（$10\% \to 20\% \to 30\% \to \dots$）。
* **晋级机制**：当行情收益率突破更高档位时（如从 $13\%$ 涨至 $21\%$），最高锁定阶梯 `highestLadderTier` 自动提升至 $20\%$，且回落计数器 `retraceCount` 重置归零，让利润充分奔跑。
* **回落容错与二次确认**：
  * **第 1 次跌破当前档位**：允许轻微回踩，仅记录警告日志，不立即平仓；
  * **连续 2 次跌破当前档位**：判定上涨动能衰竭，触发市价止盈平仓（`LADDER_TAKE_PROFIT`），锁定已锁定的阶梯收益。
* **极端跳空单边下杀保护**：
  * 若行情瞬时暴跌直接跌破上一档（如从锁定 $20\%$ 阶梯瞬跌至低于 $10\%$），无需等待第 2 次确认，立即以 `LADDER_GAP_DOWN_FORCE_TP` 触发强制市价止盈，严防穿仓。
* **止盈冷静期**：触发止盈平仓后，该币种**冷却 10 分钟**，防范在假突破或冲高回落时过早重新追高。
