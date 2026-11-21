# 大模型多厂商接入与双LLM交叉验证量化大脑改造实施方案

> **For Gemini:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task.

**Goal:** 
为 BitQuant 系统接入 Minimax、Kimi、GLM 等主流大模型并支持自定义模型选择与热配置持久化；实现最多2个LLM策略选型的双模型交叉验证与80%置信度门禁开仓机制；重构首页面板大模型决策终端，实现实时显示当前占用模型与自主连续推演原因。

**Architecture:** 
1. 后端新增 Minimax、Kimi、GLM 的 OpenAI 兼容客户端，动态从系统配置读取 API Key、Base URL 及选用 Model Name，并保留完备的本地 Fallback 量化推演内核；
2. 重构 `QuantBrainService` 与 `QuantStrategyEngine`，支持解析多模型配置，实现双模型并行/顺序推演、方向一致性判定、综合置信度计算与 >=80% 严格开仓门禁；引入后台自动推演调度器持续输出实时决策思考日志；
3. 扩展前端 `SystemSettingsModal` 为现代化模型选择与配置中心，支持按厂商配置 Key/Model/URL、配置持久化回显与至多2个决策模型的激活选择；
4. 重构前端 `LlmBrainTerminal`，移除手动切换模型，展示当前占用的模型驱动标识，大屏高亮展示实时决策原因与交叉验证思维链。

**Tech Stack:**
- 后端: Spring Boot 3.2, Java 21, MyBatis-Plus, OkHttp3, Jackson, WebSocket
- 前端: Next.js 14 (App Router), React 18, TailwindCSS, Lucide React, Axios

---

### Task 1: 扩展后端 LLM 客户端矩阵 (新增 Minimax, Kimi, GLM)

**Files:**
- Create: `bit-mq-backend/src/main/java/com/bitmq/brain/client/MinimaxLlmClient.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/brain/client/KimiLlmClient.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/brain/client/GlmLlmClient.java`
- Modify: `bit-mq-backend/src/main/resources/db/migration/V1__init_quant_schema.sql` (补充默认配置项说明)

**Step 1: 编写 MinimaxLlmClient**
支持从 `DynamicConfigService` 读取 `MINIMAX_API_KEY`、`MINIMAX_BASE_URL` (默认 `https://api.minimax.chat/v1`)、`MINIMAX_MODEL_NAME` (默认 `MiniMax-Text-01`)，实现 OpenAI 格式请求，具备本地推演 Fallback。

**Step 2: 编写 KimiLlmClient**
支持从 `DynamicConfigService` 读取 `KIMI_API_KEY`、`KIMI_BASE_URL` (默认 `https://api.moonshot.cn/v1`)、`KIMI_MODEL_NAME` (默认 `moonshot-v1-8k`)，实现 OpenAI 格式请求，具备本地推演 Fallback。

**Step 3: 编写 GlmLlmClient**
支持从 `DynamicConfigService` 读取 `GLM_API_KEY`、`GLM_BASE_URL` (默认 `https://open.bigmodel.cn/api/paas/v4`)、`GLM_MODEL_NAME` (默认 `glm-4-flash`)，实现 OpenAI 兼容格式请求，具备本地推演 Fallback。

---

### Task 2: 重构 QuantBrainService 支持双LLM交叉验证与后台自动推演

**Files:**
- Modify: `bit-mq-backend/src/main/java/com/bitmq/brain/service/QuantBrainService.java`
- Modify: `bit-mq-backend/src/main/java/com/bitmq/brain/dto/LlmDecisionDto.java`
- Modify: `bit-mq-backend/src/main/java/com/bitmq/domain/entity/LlmDecisionLog.java`
- Modify: `bit-mq-backend/src/main/java/com/bitmq/domain/dto/TelemetryMessageDto.java`
- Modify: `bit-mq-backend/src/main/java/com/bitmq/websocket/QuantTelemetryWebSocketHandler.java`

**Step 1: 升级 LlmDecisionDto**
补充双模型交叉验证详情字段（如 `primaryProvider`, `secondaryProvider`, `isCrossValidated`, `crossValidationDetail` 等）。

**Step 2: 重构 evaluateSymbol 逻辑**
- 支持解析配置中的1个或2个大模型（逗号分隔，如 `DEEPSEEK,KIMI`）。
- 若配置2个模型，依次调用或并行推演，判断方向是否完全一致：
  - 方向一致且平均置信度 >= 80%：判定交叉验证成功，通过门禁；
  - 方向不一致：强制将决策置为 `HOLD`，原因注明双方分歧细节；
  - 平均置信度 < 80%：强制将决策置为 `HOLD`，拦截开仓；
- 若配置1个模型，置信度 >= 80% 允许开仓，< 80% 拦截开仓。
- 保证日志落库及推演耗时准确。

**Step 3: 增加后台自主推演调度与 WebSocket 广播**
- 在 QuantBrainService 或独立调度器中，每 10 秒自动执行一次活跃币种推演并更新最新决策缓存。
- WebSocket 遥测报文实时同步最新推演原因与模型占用信息。

---

### Task 3: 策略引擎 QuantStrategyEngine 对齐 80% 置信度开仓门禁

**Files:**
- Modify: `bit-mq-backend/src/main/java/com/bitmq/strategy/engine/QuantStrategyEngine.java`

**Step 1: 校验开仓触发逻辑**
- 确保开仓前检查大模型决策 `decision.getConfidence() >= 80` 且决策为 `BUY_LONG` 或 `SELL_SHORT`。
- 如果置信度不足 80 或决策为 `HOLD`，不发起任何委托订单。

---

### Task 4: 前端接口层与数据模型更新

**Files:**
- Modify: `bit-mq-web/src/lib/modules/quant/models/response/llmDecision.response.ts`
- Modify: `bit-mq-web/src/lib/modules/quant/models/response/systemConfig.response.ts`
- Modify: `bit-mq-web/src/lib/axios/NetWorkController.ts`

**Step 1: 更新模型接口与定义**
支持保存模型特定配置（Key, ModelName, BaseUrl）和查询当前可用模型配置。

---

### Task 5: 重构大模型配置中心 SystemSettingsModal

**Files:**
- Modify: `bit-mq-web/src/components/dashboard/SystemSettingsModal.tsx`

**Step 1: 模型配置功能升级**
- 厂商选择器：DeepSeek, Minimax, Kimi, GLM, OpenAI, Claude, Gemini；
- 表单输入：API Key、模型名快捷预设（下拉/快捷选择）+ 自定义输入、Base URL；
- 保存并持久化到系统配置；
- 已配置大模型卡片列表展示，支持回显与编辑修改；
- 策略决策模型选择器：允许用户在已配置模型中选择至多 2 个模型用于策略交叉验证，并在界面上实时提示当前验证模式。

---

### Task 6: 重构首页面板 LlmBrainTerminal

**Files:**
- Modify: `bit-mq-web/src/components/dashboard/LlmBrainTerminal.tsx`
- Modify: `bit-mq-web/src/app/page.tsx`

**Step 1: 终端面板升级**
- 移除手动模型切换按钮组；
- 顶部展示当前正常使用的模型标识（例如：`[占用模型: DEEPSEEK + KIMI | 双模型交叉验证]`）；
- 核心区域实时高亮展示大模型决策原因、置信度徽章、各模型研判意见；
- 历史思维链流水自动轮询/WS联动刷新，无须用户手动点击即时推演即可看到后台实时推演结果。

---

### Task 7: 编译验证与端到端测试

**Files:**
- 后端: `./gradlew compileJava` 验证编译与依赖无误
- 前端: `npx tsc --noEmit` 验证 TypeScript 语法与类型安全
