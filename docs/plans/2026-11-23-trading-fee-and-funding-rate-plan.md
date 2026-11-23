# 交易手续费与资金费率全流程核算及净收益风控改造实施方案

> **For Gemini:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task.

**Goal:** 
为 BitQuant 量化交易系统建立完整的交易手续费（开仓/平仓）与资金费率（Funding Rate）核算体系，抽离统一的持仓盈亏与费用计算引擎 `PositionPnLCalculator`，并将每秒持仓盯盘、-10% 刚性硬止损与阶梯移动止盈全面升级为基于真实净收益率（Net ROI）评估，实现系统内部记录与交易所真实仓位/钱包资金 100% 账实一致。

**Architecture:** 
1. 数据库新增 Flyway `V2__add_fees_and_funding_rate.sql` 迁移脚本，在持仓表与订单表扩充开平仓手续费、累计资金费、净盈亏与净收益率字段；
2. 独立抽离 `PositionPnLCalculator` 服务组件，统一封装多空价差毛利、Taker 手续费（0.05%）预估、跨周期资金费（8小时周期）计算及净收益率计算，供策略引擎、WebSocket 遥测及 Controller 统一调用；
3. 重构 `QuantStrategyEngine`：开仓时精确记录开仓手续费，盯盘期间每秒动态扣除双边手续费与累计资金费得到真实 `netRoi`，并驱动 `HardStopLossRule` 与 `LadderRetraceProfitRule` 进行净值风控；平仓时执行精准净利结算与资金对账；
4. 补充完备的单元测试，验证高杠杆多空场景下的手续费扣除、资金费累计、净收益率计算及净止损止盈触发逻辑；更新 README.md 风控文档。

**Tech Stack:**
- Spring Boot 3.2, Java 21, MyBatis-Plus, Flyway, JUnit 5, Mockito, Lombok, Swagger OpenAPI

---

### Task 1: 数据库与实体层升级 (Flyway V2 & Entity/DTO)

**Files:**
- Create: `bit-mq-backend/src/main/resources/db/migration/V2__add_fees_and_funding_rate.sql`
- Modify: `bit-mq-backend/src/main/java/com/bitmq/domain/entity/TradingPosition.java`
- Modify: `bit-mq-backend/src/main/java/com/bitmq/domain/entity/TradeOrder.java`
- Modify: `bit-mq-backend/src/main/java/com/bitmq/domain/dto/LivePositionResponseDto.java`
- Modify: `bit-mq-backend/src/main/java/com/bitmq/exchange/model/ExchangeOrderResult.java`

**Step 1: 编写 Flyway V2 迁移脚本**
在 `V2__add_fees_and_funding_rate.sql` 中为 `t_trading_position` 和 `t_trade_order` 添加字段：
- `t_trading_position`:
  - `open_fee` DECIMAL(24, 8) NOT NULL DEFAULT 0.00000000 COMMENT '开仓手续费 (USDT)'
  - `accumulated_funding_fee` DECIMAL(24, 8) NOT NULL DEFAULT 0.00000000 COMMENT '累计资金费用 (USDT)'
  - `last_funding_time` DATETIME COMMENT '最近一次资金费结算时间'
  - `net_unrealized_pnl` DECIMAL(24, 8) NOT NULL DEFAULT 0.00000000 COMMENT '扣除双边手续费与资金费后的净浮动盈亏 (USDT)'
  - `net_unrealized_pnl_pct` DECIMAL(10, 4) NOT NULL DEFAULT 0.0000 COMMENT '净收益率 (用于净值止损止盈)'
- `t_trade_order`:
  - `funding_fee` DECIMAL(24, 8) NOT NULL DEFAULT 0.00000000 COMMENT '平仓时累计扣除/收取的资金费 (USDT)'
  - `net_realized_pnl` DECIMAL(24, 8) NOT NULL DEFAULT 0.00000000 COMMENT '净实现盈亏 (USDT)'
  - `net_realized_pnl_pct` DECIMAL(10, 4) NOT NULL DEFAULT 0.0000 COMMENT '净实现收益率'

**Step 2: 更新实体与 DTO**
同步更新 `TradingPosition`、`TradeOrder`、`LivePositionResponseDto`、`ExchangeOrderResult` 等对象，并使用 `@Schema` 补充 Swagger 字段文档。

---

### Task 2: 独立抽离持仓与费用计算引擎 `PositionPnLCalculator`

**Files:**
- Create: `bit-mq-backend/src/main/java/com/bitmq/strategy/calculator/PositionPnLCalculator.java`
- Create: `bit-mq-backend/src/test/java/com/bitmq/strategy/PositionPnLCalculatorTest.java`

**Step 1: 编写单元测试**
测试场景涵盖：
1. 做多 (LONG) 和做空 (SHORT) 的毛价差浮盈亏计算；
2. 5x / 10x 杠杆下双边 0.05% Taker 手续费扣减对净收益率（Net ROI）的真实折算；
3. 资金费率正负结算（做多持仓遇正费率扣费，遇负费率补贴；做空相反）；
4. 综合净未实现盈亏与净收益率计算精度。

**Step 2: 实现 `PositionPnLCalculator`**
包含方法：
- `calculateGrossPnl(String side, BigDecimal entryPrice, BigDecimal currentPrice, BigDecimal quantity)`
- `calculateTakerFee(BigDecimal price, BigDecimal quantity)`
- `calculateFundingFee(String side, BigDecimal markPrice, BigDecimal quantity, BigDecimal fundingRate)`
- `evaluatePositionNetPnl(TradingPosition position, BigDecimal currentPrice, BigDecimal currentFundingRate)`: 返回综合计算实体 `PositionNetPnlResult`。

---

### Task 3: 重构策略引擎开仓、持仓盯盘与平仓风控

**Files:**
- Modify: `bit-mq-backend/src/main/java/com/bitmq/strategy/engine/QuantStrategyEngine.java`
- Modify: `bit-mq-backend/src/main/java/com/bitmq/exchange/gateway/PaperTradingGateway.java`
- Modify: `bit-mq-backend/src/main/java/com/bitmq/websocket/QuantTelemetryWebSocketHandler.java`
- Modify: `bit-mq-backend/src/main/java/com/bitmq/controller/AppPositionController.java`

**Step 1: 开仓时精确记录开仓手续费**
在 `executeOpenPosition` 时，通过 `result.getFee()` 或 `calculator.calculateTakerFee` 记录到 `TradingPosition.openFee`，并从账户余额中剔除。

**Step 2: 盯盘监控接入净收益率与资金费**
在 `monitorActivePosition` 中：
1. 调用 `PositionPnLCalculator`，传入最新标记价格与资金费率；
2. 若跨越 8 小时资金费窗口（或检测到新一期资金费已产生），自动累加资金费到 `position.accumulatedFundingFee` 并更新 `lastFundingTime`；
3. 将得到的 `netUnrealizedPnlPct`（真实到手净收益率）传入 `hardStopLossRule.shouldStopLoss` 和 `ladderRule.evaluate`；
4. 使得 -10% 硬止损和 +10% 阶梯移动止盈严格依据**扣费后的净利润**执行！

**Step 3: 平仓结算净盈亏对账**
在 `closePosition` 时：
1. 结算最终的 `actualCloseFee` 和累计 `fundingFee`；
2. 写入 `TradeOrder` 的 `fee`、`fundingFee`、`realizedPnl`（毛盈亏）、`netRealizedPnl`（净到手利润）与 `netRealizedPnlPct`；
3. 模拟盘与实盘统一该净利润结算标准。

**Step 4: WebSocket 遥测与 Controller 对齐**
在 `QuantTelemetryWebSocketHandler` 和 `AppPositionController` 中统一复用 `PositionPnLCalculator`，回传净盈亏、双边手续费与资金费详情给前端大屏。

---

### Task 4: 单元测试验证与全流程回归

**Files:**
- Modify: `bit-mq-backend/src/test/java/com/bitmq/strategy/HardStopLossRuleTest.java`
- Modify: `bit-mq-backend/src/test/java/com/bitmq/strategy/LadderRetraceProfitRuleTest.java`
- Run: `./gradlew test`

**Step 1: 验证净止损与净止盈**
验证当毛价差亏损 -9.2% 但由于双边手续费磨损实际净亏损达 -10.1% 时，系统能够精准触发净值硬止损，消灭漏止损风险。

**Step 2: 运行全量单元测试与编译检查**
确保所有测试 100% 通过，代码无编译报错。

---

### Task 5: 更新 README.md 风控文档

**Files:**
- Modify: `README.md`

更新系统核心业务文档，在止盈止损与开仓流程中清晰标注手续费（开仓/平仓）与资金费率的计算公式、扣除时机与净值风控保障。
