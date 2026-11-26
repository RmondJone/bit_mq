package com.bitmq.brain.util;

import com.bitmq.brain.dto.LlmDecisionDto;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 大模型通用工具类：统一处理模型名清洗、Anthropic 端点构建与结构化决策 JSON 解析
 *
 * 时间：2026/11/23
 * 作者：BitQuant
 */
@Slf4j
public final class LlmModelUtil {

    private static final Pattern THINK_BLOCK_PATTERN = Pattern.compile("(?is)<think>.*?</think>");

    private LlmModelUtil() {
    }

    /**
     * 剥离模型名称中的客户端上下文窗口标记（如 [1m]、[1M]、[128k]、[200k]、[beta] 等）。
     * 上游各大模型 API 服务端（如 MiniMax、智谱 GLM、DeepSeek 等）并不识别此类本地客户端标记，
     * 必须在发起网络请求前剥离后发送，否则会引发 HTTP 400 unknown model 错误。
     *
     * @param modelName 原始模型名称
     * @return 纯净的标准服务端模型名称
     */
    public static String sanitizeModelName(String modelName) {
        if (modelName == null) {
            return "";
        }
        String clean = modelName.trim();
        // 剥离所有方括号包裹的上下文标记
        clean = clean.replaceAll("\\[.*?\\]", "").trim();
        return clean;
    }

    /**
     * 构建 Anthropic Messages API 的标准端点地址
     * 对齐 CCSwitch 的 build_url 算法：去除冗余斜杠、补充 /v1/messages、消除 /v1/v1
     *
     * @param baseUrl 基础地址
     * @return 完整的 Messages API 端点
     */
    public static String buildAnthropicMessagesUrl(String baseUrl) {
        if (baseUrl == null || baseUrl.trim().isEmpty()) {
            return "https://open.bigmodel.cn/api/anthropic/v1/messages";
        }
        String clean = baseUrl.trim();
        while (clean.endsWith("/")) {
            clean = clean.substring(0, clean.length() - 1);
        }

        String lower = clean.toLowerCase();
        String resultUrl;
        if (lower.endsWith("/v1/messages")) {
            resultUrl = clean;
        } else if (lower.endsWith("/messages")) {
            resultUrl = clean;
        } else if (lower.endsWith("/v1")) {
            resultUrl = clean + "/messages";
        } else {
            resultUrl = clean + "/v1/messages";
        }

        while (resultUrl.contains("/v1/v1")) {
            resultUrl = resultUrl.replace("/v1/v1", "/v1");
        }
        return resultUrl;
    }

    /**
     * 清洗大模型返回文本中的思考标签 (<think>...</think>)、Markdown 代码块与前后多余解释文字，提取标准 JSON 对象
     */
    public static String extractJsonObject(String rawContent) {
        if (rawContent == null) {
            return "";
        }
        String clean = THINK_BLOCK_PATTERN.matcher(rawContent).replaceAll("").trim();
        if (clean.startsWith("```json")) {
            clean = clean.substring(7);
        } else if (clean.startsWith("```")) {
            clean = clean.substring(3);
        }
        if (clean.endsWith("```")) {
            clean = clean.substring(0, clean.length() - 3);
        }
        clean = clean.trim();
        int firstBrace = clean.indexOf('{');
        int lastBrace = clean.lastIndexOf('}');
        if (firstBrace >= 0 && lastBrace > firstBrace) {
            return clean.substring(firstBrace, lastBrace + 1).trim();
        }
        return clean;
    }

    /**
     * 统一解析各家大模型返回的结构化量化决策 JSON；解析失败返回 null 以便调用方使用真实行情快照降级
     */
    public static LlmDecisionDto parseDecisionResponse(
            ObjectMapper objectMapper,
            String content,
            String provider,
            String modelName,
            String fallbackSymbol,
            int defaultConfidence,
            String defaultRisk
    ) {
        if (content == null || content.trim().isEmpty()) {
            return null;
        }
        try {
            String cleanJson = extractJsonObject(content);
            JsonNode decisionNode = objectMapper.readTree(cleanJson);
            String rawDecision = decisionNode.path("decision").asText("HOLD").trim().toUpperCase(Locale.ROOT);
            String parsedDecision = switch (rawDecision) {
                case "BUY_LONG", "SELL_SHORT", "HOLD", "CLOSE" -> rawDecision;
                default -> "HOLD";
            };
            String parsedSymbol = decisionNode.path("targetSymbol").asText(fallbackSymbol);
            if (parsedSymbol == null || parsedSymbol.trim().isEmpty()) {
                parsedSymbol = fallbackSymbol;
            }
            int parsedConfidence = Math.max(0, Math.min(100, decisionNode.path("confidence").asInt(defaultConfidence)));
            int rawLeverage = decisionNode.path("suggestedLeverage").asInt(5);
            int parsedLeverage = rawLeverage > 0 ? Math.max(2, Math.min(10, rawLeverage)) : 5;
            String parsedRegime = decisionNode.path("marketRegime").asText("CHOPPY");
            String parsedReasoning = decisionNode.path("reasoning").asText();
            String parsedRisk = decisionNode.path("riskWarning").asText(defaultRisk);

            if (parsedReasoning == null || parsedReasoning.trim().isEmpty()) {
                parsedReasoning = String.format("%s模型对 %s 综合指标推演判定：%s", provider, fallbackSymbol, parsedDecision);
            }

            return LlmDecisionDto.builder()
                    .decision(parsedDecision)
                    .targetSymbol(parsedSymbol.trim().toUpperCase(Locale.ROOT))
                    .confidence(parsedConfidence)
                    .suggestedLeverage(parsedLeverage)
                    .marketRegime(parsedRegime)
                    .reasoning(parsedReasoning)
                    .riskWarning(parsedRisk)
                    .primaryProvider(provider + "(" + modelName + ")")
                    .rawResponse(content)
                    .build();
        } catch (Exception e) {
            log.warn("{} 返回非标准JSON，准备使用本地量化推演降级: {}", provider, e.getMessage());
            return null;
        }
    }

    /**
     * 统一拼接发送给大模型的完整提示词（System Prompt + User Prompt）
     */
    public static String formatLlmPrompt(LlmDecisionDto decision) {
        if (decision == null) {
            return "";
        }
        String sys = decision.getSystemPrompt() != null ? decision.getSystemPrompt() : "";
        String usr = decision.getUserPrompt() != null ? decision.getUserPrompt() : "";
        if (sys.isEmpty() && usr.isEmpty()) {
            return "";
        }
        return "=== System Prompt ===\n" + sys + "\n\n=== User Prompt ===\n" + usr;
    }

    /**
     * 统一提取大模型原始分析返回内容，缺失时回退为决策推演理由
     */
    public static String resolveLlmRawResponse(LlmDecisionDto decision) {
        if (decision == null) {
            return "";
        }
        if (decision.getRawResponse() != null && !decision.getRawResponse().isBlank()) {
            return decision.getRawResponse();
        }
        return decision.getReasoning() != null ? decision.getReasoning() : "";
    }
}
