# 实盘与模拟仓完全隔离改造实施方案 (Live vs Paper Separation Implementation Plan)

> **For Gemini:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task.

**Goal:** 实现实盘（Live）与高保真模拟仓（Paper）在顶部切换控制、实时持仓监控、历史订单明细、策略执行引擎以及资产账户维度的彻底解耦与隔离。

**Architecture:** 
1. 后端在持仓查询、订单明细分页、策略调度心跳及遥测推送中，严格按照 `isPaper` 标识与 `exchange_type` 隔离（`PAPER` 与 非`PAPER`如 `BINANCE`/`OKX`/`BYBIT`）。
2. 前端顶部导航栏实现直观模式切换分段按钮（`[ 📝 模拟仓 | ⚡ 交易所实盘 ]`），持仓卡片明确标识当前模式，订单历史表格按当前激活模式拉取对应数据，拒绝任何跨模式数据混淆。

**Tech Stack:** Spring Boot 3.2, MyBatis Plus, MySQL, Next.js 14 (App Router), React, Tailwind CSS, TypeScript.

---

### Task 1: 后端历史订单分页接口支持模式过滤 (AppTradeHistoryController)

**Files:**
- Modify: `bit-mq-backend/src/main/java/com/bitmq/domain/dto/OrderHistoryParamDto.java`
- Modify: `bit-mq-backend/src/main/java/com/bitmq/controller/AppTradeHistoryController.java:25-45`

**Step 1:** 在 `OrderHistoryParamDto` 中增加 `isPaper` 字段注解与定义。
```java
@Schema(description = "模式过滤: 1 模拟仓, 0 实盘, 空则查全部", example = "1")
private Integer isPaper;
```

**Step 2:** 在 `AppTradeHistoryController.java` 中增加条件构造器过滤：
```java
if (param.getIsPaper() != null) {
    wrapper.eq(TradeOrder::getIsPaper, param.getIsPaper());
}
```

---

### Task 2: 后端持仓查询与 WebSocket 遥测严格按模式隔离

**Files:**
- Modify: `bit-mq-backend/src/main/java/com/bitmq/controller/AppPositionController.java:37-46`
- Modify: `bit-mq-backend/src/main/java/com/bitmq/websocket/QuantTelemetryWebSocketHandler.java:90-98`
- Modify: `bit-mq-backend/src/main/java/com/bitmq/controller/AppStrategyController.java:104-107`

**Step 1:** 在 `AppPositionController.java` 中支持按当前模式或指定参数过滤持仓：
```java
@Operation(summary = "获取当前实时活动持仓快照")
@GetMapping("/current")
public Result<LivePositionResponseDto> getCurrentPosition(@RequestParam(value = "isPaper", required = false) Integer isPaper) {
    StrategyConfig config = strategyEngine.getOrCreateConfig();
    int paperMode = isPaper != null ? isPaper : (config.getIsPaperMode() != null ? config.getIsPaperMode() : 1);
    
    LambdaQueryWrapper<TradingPosition> wrapper = new LambdaQueryWrapper<TradingPosition>()
            .eq(TradingPosition::getStatus, "OPEN");
    if (paperMode == 1) {
        wrapper.eq(TradingPosition::getExchangeType, "PAPER");
    } else {
        wrapper.ne(TradingPosition::getExchangeType, "PAPER");
    }
    TradingPosition pos = tradingPositionMapper.selectOne(wrapper.last("LIMIT 1"));
...
```

**Step 2:** 在 `QuantTelemetryWebSocketHandler.java` 中根据 `config.getIsPaperMode()` 严格过滤持仓。

**Step 3:** 在 `AppStrategyController.java` 中根据 `config.getIsPaperMode()` 统计 `activeCount`。

---

### Task 3: 策略引擎循环与平仓逻辑按模式隔离

**Files:**
- Modify: `bit-mq-backend/src/main/java/com/bitmq/strategy/engine/QuantStrategyEngine.java:140-170`

**Step 1:** `strategyTickLoop` 中只监控当前策略激活模式对应的活动持仓：
```java
boolean isPaper = config.getIsPaperMode() != null && config.getIsPaperMode() == 1;
LambdaQueryWrapper<TradingPosition> posWrapper = new LambdaQueryWrapper<TradingPosition>()
        .eq(TradingPosition::getStatus, "OPEN");
if (isPaper) {
    posWrapper.eq(TradingPosition::getExchangeType, "PAPER");
} else {
    posWrapper.ne(TradingPosition::getExchangeType, "PAPER");
}
TradingPosition activePosition = tradingPositionMapper.selectOne(posWrapper.last("LIMIT 1"));
```

**Step 2:** `closePositionManually` 和 `killSwitch` 支持隔离。

---

### Task 4: 前端请求模型与网络控制器更新

**Files:**
- Modify: `bit-mq-web/src/lib/modules/quant/models/request/orderHistory.request.ts`
- Modify: `bit-mq-web/src/lib/axios/NetWorkController.ts:47-51`

**Step 1:** `orderHistory.request.ts` 补充 `isPaper?: number`。
**Step 2:** `NetWorkController.getCurrentPosition(isPaper?: number)` 传递参数。

---

### Task 5: 顶部导航栏增加模式切换分段按钮 (OverviewHeader)

**Files:**
- Modify: `bit-mq-web/src/components/dashboard/OverviewHeader.tsx`

**Step 1:** 将右侧纯展示的静态标签重构成切换开关分段器：
- 渲染 `[ 📝 模拟仓 | ⚡ 交易所实盘 ]`
- 切换到实盘时弹出二次确认警示框；
- 点击调用 `NetWorkController.updateStrategyConfig({ isPaperMode })` 并触发刷新；
- 界面视觉高亮（模拟仓琥珀金、实盘科技蓝）。

---

### Task 6: 持仓卡片与历史订单表格隔离显示

**Files:**
- Modify: `bit-mq-web/src/components/dashboard/LivePositionCard.tsx`
- Modify: `bit-mq-web/src/components/dashboard/TradeHistoryTable.tsx`
- Modify: `bit-mq-web/src/app/page.tsx`

**Step 1:** `LivePositionCard` 增加当前模式标识（【模拟持仓】vs【实盘持仓】），空仓时提示相应模式的防守状态。
**Step 2:** `TradeHistoryTable` 接收 `isPaperMode` 参数，根据激活模式展示对应的订单明细，支持表格内部即时切换，并在每行增加模式标签。
**Step 3:** `page.tsx` 连接状态，确保头部切换时，持仓卡片和订单历史表全量无缝响应。

---

### Task 7: 编译验证与端到端测试

**Step 1:** 后端运行 `./gradlew compileJava && ./gradlew test`
**Step 2:** 前端运行 `npx tsc --noEmit`
**Step 3:** 重新构建容器并测试切换模式 API
