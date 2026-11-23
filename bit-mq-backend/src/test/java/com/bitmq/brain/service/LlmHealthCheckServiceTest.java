package com.bitmq.brain.service;

import com.bitmq.config.dynamic.DynamicConfigService;
import com.bitmq.domain.dto.CheckLlmConfigParamDto;
import com.bitmq.domain.dto.LlmCheckResultResponseDto;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

class LlmHealthCheckServiceTest {

    private final DynamicConfigService configService = Mockito.mock(DynamicConfigService.class);
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final LlmHealthCheckService healthCheckService = new LlmHealthCheckService(configService, objectMapper);

    @Test
    @DisplayName("未传入或未配置 API Key 时应直接返回不可用")
    void shouldReturnUnavailableWhenNoApiKey() {
        when(configService.getConfig("GLM_API_KEY", "")).thenReturn("");

        CheckLlmConfigParamDto param = CheckLlmConfigParamDto.builder()
                .provider("GLM")
                .apiKey("")
                .build();

        LlmCheckResultResponseDto result = healthCheckService.checkLlmHealth(param);

        assertNotNull(result);
        assertFalse(result.getAvailable());
        assertEquals("GLM", result.getProvider());
        assertTrue(result.getMessage().contains("未检测到有效的 API Key"));
    }

    @Test
    @DisplayName("掩码Key且后端无配置时应拦截提示输入Key")
    void shouldReturnUnavailableWhenMaskedKeyAndNoDbConfig() {
        when(configService.getConfig("DEEPSEEK_API_KEY", "")).thenReturn("");

        CheckLlmConfigParamDto param = CheckLlmConfigParamDto.builder()
                .provider("DEEPSEEK")
                .apiKey("sk-***abc")
                .build();

        LlmCheckResultResponseDto result = healthCheckService.checkLlmHealth(param);

        assertNotNull(result);
        assertFalse(result.getAvailable());
        assertTrue(result.getMessage().contains("未检测到有效的 API Key"));
    }

    @Test
    @DisplayName("验证 Anthropic Messages 端点构建算法 (对齐 CCSwitch build_url)")
    void testBuildAnthropicMessagesUrl() {
        // 智谱 GLM Anthropic 路径
        assertEquals("https://open.bigmodel.cn/api/anthropic/v1/messages",
                healthCheckService.buildAnthropicMessagesUrl("https://open.bigmodel.cn/api/anthropic"));

        // Anthropic 官方路径
        assertEquals("https://api.anthropic.com/v1/messages",
                healthCheckService.buildAnthropicMessagesUrl("https://api.anthropic.com"));

        // 已经带有 /v1/messages 的完整路径
        assertEquals("https://api.anthropic.com/v1/messages",
                healthCheckService.buildAnthropicMessagesUrl("https://api.anthropic.com/v1/messages"));

        // 带有尾部斜杠的路径
        assertEquals("https://api.moonshot.cn/anthropic/v1/messages",
                healthCheckService.buildAnthropicMessagesUrl("https://api.moonshot.cn/anthropic/"));

        // 带有 /v1 的中转网关
        assertEquals("https://my-proxy.com/v1/messages",
                healthCheckService.buildAnthropicMessagesUrl("https://my-proxy.com/v1"));
    }

    @Test
    @DisplayName("验证模型名称自动剥离客户端上下文窗口标记 [1m]、[1M]、[200k] 等")
    void testSanitizeModelName() {
        assertEquals("MiniMax-M3", healthCheckService.sanitizeModelName("MiniMax-M3[1m]"));
        assertEquals("MiniMax-M3", healthCheckService.sanitizeModelName("MiniMax-M3[1M] "));
        assertEquals("MiniMax-M3", healthCheckService.sanitizeModelName("MiniMax-M3 [1m]"));
        assertEquals("MiniMax-M3.1-Flash", healthCheckService.sanitizeModelName("MiniMax-M3.1-Flash[1m]"));
        assertEquals("glm-5.3", healthCheckService.sanitizeModelName("glm-5.3[1m]"));
        assertEquals("claude-3-5-sonnet-20241022", healthCheckService.sanitizeModelName("claude-3-5-sonnet-20241022[200k]"));
        assertEquals("deepseek-chat", healthCheckService.sanitizeModelName("deepseek-chat[128k]"));
        assertEquals("MiniMax-M3", healthCheckService.sanitizeModelName("MiniMax-M3"));
    }

    @Test
    @DisplayName("验证 MiniMax Coding Plan 报文解析 (对齐 CCSwitch parse_minimax_tiers)")
    void testParseMinimaxTiersFromCcSwitchSample() throws Exception {
        // CCSwitch 真实测试报文：包含 general 与 video 两个模型，weekly_status=3 无周限额
        String json = """
            {
              "model_remains": [
                {
                  "model_name": "general",
                  "start_time": 1780347600000,
                  "end_time": 1780365600000,
                  "remains_time": 4161372,
                  "current_interval_remaining_percent": 99.0,
                  "current_interval_status": 1,
                  "current_weekly_total_count": 0,
                  "current_weekly_usage_count": 0,
                  "weekly_start_time": 1780243200000,
                  "weekly_end_time": 1780848000000,
                  "weekly_remains_time": 486561372,
                  "current_weekly_status": 3,
                  "current_weekly_remaining_percent": 100.0
                },
                {
                  "model_name": "video",
                  "current_interval_remaining_percent": 100.0,
                  "current_weekly_status": 3,
                  "current_weekly_remaining_percent": 100.0
                }
              ],
              "base_resp": { "status_code": 0, "status_msg": "success" }
            }
            """;

        com.bitmq.domain.dto.CodePlanQuotaInfoDto quota = healthCheckService.parseMinimaxTiers(objectMapper.readTree(json));

        assertNotNull(quota);
        assertTrue(quota.getQuerySuccess());
        // 5小时已用: 100.0 - 99.0 = 1.0%
        assertEquals(1.0, quota.getFiveHourPercentage());
        assertEquals("MiniMax TokenPlan", quota.getPlanLevel());
        assertNotNull(quota.getFiveHourResetCountdown());
        // weekly_status=3 为无周限制套餐
        assertEquals(0.0, quota.getWeeklyPercentage());
        assertTrue(quota.getWeeklyResetCountdown().contains("无周限额限制"));
    }

    @Test
    @DisplayName("验证 MiniMax 周限额耗尽状态 (status=2 时周已用 100%)")
    void testParseMinimaxWeeklyStatusExhausted() throws Exception {
        String json = """
            {
              "model_remains": [
                {
                  "model_name": "general",
                  "current_interval_remaining_percent": 80.0,
                  "current_weekly_remaining_percent": 0.0,
                  "current_weekly_status": 2,
                  "weekly_end_time": 1780848000000
                }
              ]
            }
            """;

        com.bitmq.domain.dto.CodePlanQuotaInfoDto quota = healthCheckService.parseMinimaxTiers(objectMapper.readTree(json));

        assertNotNull(quota);
        assertEquals(20.0, quota.getFiveHourPercentage());
        assertEquals(100.0, quota.getWeeklyPercentage());
    }
}
