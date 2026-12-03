# 策略停止后彻底停用自动开仓/止盈/止损 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 策略为 `STOPPED` 时，系统不再自动开仓、不再执行代码级止盈/止损，同时撤销交易所侧止损条件单，仓位完全交还用户手动管理；重新启动策略后自动恢复全部托管能力。

**Architecture:** 以 `StrategyConfig.status` 作为唯一开关。`strategyTickLoop` 已按状态早退，本次补齐三个此前未被状态约束的入口：①停止时撤销交易所条件单；②启动时重挂交易所条件单；③停止期间修改止损配置/启动对账/后台对账不得向交易所下任何单。交易所网关补齐 Bybit 的止损取消/重挂与 Binance 的止损重挂能力。

**Tech Stack:** Java 17 + Spring Boot 3.2 + MyBatis-Plus；Next.js App Router 前端。

**Spec:** 用户需求（本会话）：停止策略后自动开仓、止盈、止损全部跟随停止，用户完全自主控制仓位。

## Global Constraints

- 禁止 git commit（用户全局规则）。
- 禁止使用 worktree。
- 所有账户级操作失败只告警，不得阻断停止/启动主流程。
- 代码注释沿用项目风格（`注释/时间/作者`）。
- MyBatis-Plus `updateById` 默认忽略 null，清空 `stopLossOrderId` 必须用 `LambdaUpdateWrapper.set(field, null)`。

## Review Focus

1. 停止时交易所接口超时/失败：停止动作仍须成功返回，本地持仓保持 OPEN，并记录告警。
2. 停止过程中恰好有 1 秒 tick 在执行：不得在状态已落库为 STOPPED 后再触发自动平仓。
3. 启动时的重挂失败：本地必须有代码级止损兜底，不能因交易所失败导致裸奔。
4. 停止期间修改硬止损配置：只能更新本地参考价，绝不能调用交易所。
5. 用户停机期间手动在交易所挂止损：系统不得在停止状态下（含重启对账）误删用户的手动止损单。

---

### Task 1: 策略停止/启动生命周期接管交易所止损单

**Files:**
- Modify: `bit-mq-backend/src/main/java/com/bitmq/strategy/engine/QuantStrategyEngine.java`
- Test: `bit-mq-backend/src/test/java/com/bitmq/strategy/QuantStrategyEngineStopControlTest.java`

**Interfaces:**
- Produces:
  - `private void cancelExchangeStopLossOrders()`
  - `private void cancelExchangeStopLossOrder(TradingPosition pos)`
  - `private void rearmExchangeStopLossOrders(StrategyConfig config)`
  - `private boolean isStrategyRunning()`

- [ ] **Step 1: 停止时撤销交易所止损单**

`stopStrategy()` 在状态落库为 `STOPPED` 后调用 `cancelExchangeStopLossOrders()`；遍历 OPEN 持仓，按持仓所属网关调用 `cancelStopLossOrders(symbol)`，成功后将 `exchangeSlSynced` 置 0 并用 `LambdaUpdateWrapper` 清空 `stopLossOrderId`。失败仅 warn。

- [ ] **Step 2: 启动时重挂交易所止损单**

`startStrategy()` 在状态置为 RUNNING 后调用 `rearmExchangeStopLossOrders(config)`：先 `syncPositions` 对齐真实持仓，再按 `hardStopLossRule.resolveHardStopLossPct → adjustForRoundTripFee → calculateStopLossPrice` 计算止损价，调用 `replaceStopLossOrder`；成功置 `exchangeSlSynced=1`，失败保留本地价格并置 0（运行期由代码兜底）。

- [ ] **Step 3: 关闭 tick 与停止动作之间的竞态窗口**

`monitorActivePosition` 在两次 `closePosition` 之前调用 `isStrategyRunning()`（实时查库），已停止则跳过本轮自动平仓并记录日志。

- [ ] **Step 4: 测试**

新增 `QuantStrategyEngineStopControlTest`：
- stop 时对每笔 OPEN 持仓调用 `cancelStopLossOrders`，成功后本地标记清零。
- start 时对 OPEN 持仓调用 `replaceStopLossOrder`，成功后 `exchangeSlSynced=1` 且价格写入。
- `stopStrategy` 在网关取消抛异常时不抛出，状态仍为 STOPPED。

---

### Task 2: 配置变更 / 启动对账 / 后台对账受策略状态约束

**Files:**
- Modify: `QuantStrategyEngine.java`

- [ ] **Step 1: `syncStopLossOnConfigChange`**

停止状态：只更新本地 `stopLossPrice` 参考值并 `updateById`，直接 `continue`，不再调用 `replaceStopLossOrder`，也不改写 `exchangeSlSynced`。运行状态保持原有「已破线立即平仓，否则重挂」。

- [ ] **Step 2: `reconcileExchangeDataOnBoot`**

RUNNING → `tightenLooserStopLossOrders`；非 RUNNING → 只同步持仓与订单，不向交易所提交任何委托（避免误删用户停机期间手动挂出的止损单）。

- [ ] **Step 3: `scheduledBackgroundReconcile`（仅非 RUNNING 执行）**

保持纯对账：只同步持仓与订单流水，绝不撤单/挂单。停止瞬间的撤单是一次性动作，失败仅告警。

- [ ] **Step 4: 测试**

在 `QuantStrategyEngineStopControlTest` 增加：STOPPED 下 `syncStopLossOnConfigChange` 不调用 `replaceStopLossOrder`，仅更新本地价格。

---

### Task 3: 交易所网关能力补齐（Bybit / Binance）

**Files:**
- Modify: `bit-mq-backend/src/main/java/com/bitmq/exchange/gateway/BybitFuturesGateway.java`
- Modify: `bit-mq-backend/src/main/java/com/bitmq/exchange/gateway/BinanceFuturesGateway.java`

- [ ] **Step 1: Bybit `cancelStopLossOrders`**

调用 `POST /v5/position/trading-stop`，`stopLoss="0"`、`tpslMode="Full"`。`retCode=0` 视为成功；`34040`（未修改）与 `110017`（无持仓）视为无需处理，返回 true。

- [ ] **Step 2: Bybit `replaceStopLossOrder`**

tickSize 对齐后调用同接口写入 `stopLoss`、`slTriggerBy=MarkPrice`、`tpslMode=Full`、`slOrderType=Market`，成功返回 `stopLossSynced=true`。

- [ ] **Step 3: Binance `replaceStopLossOrder`**

先 `cancelOpenAlgoOrders`，再用 `ExchangeOrderParam.builder().symbol/.positionSide/.stopLossPrice` 复用 `syncStopLossAfterOpen(acc, param, null)` 下条件单。

---

### Task 4: 前端停止确认提示

**Files:**
- Modify: `bit-mq-web/src/components/dashboard/StrategyControlPanel.tsx`
- Modify: `bit-mq-web/src/components/dashboard/MobileOverviewSummary.tsx`

- [ ] **Step 1: 停止前二次确认**

当 `isRunning && (status?.activePositionsCount ?? 0) > 0` 时，`modal.confirm` 提示：停止后将撤销交易所止盈止损条件单并停止自动开仓/止盈/止损，现有持仓需手动管理。取消则不执行。

- [ ] **Step 2: 文案**

确认按钮「停止并自主管理」，取消按钮「继续运行」。

---

### Task 5: 文档与验证

**Files:**
- Modify: `README.md`

- [ ] **Step 1: README 补充「策略启停与自动托管边界」小节**
- [ ] **Step 2: 运行 `./gradlew test --offline`**

基线：66 个测试 10 个既有失败（与本需求无关）。验收标准：新增测试全部通过，失败总数不增加。
