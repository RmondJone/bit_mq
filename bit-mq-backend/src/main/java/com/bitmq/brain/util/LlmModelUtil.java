package com.bitmq.brain.util;

/**
 * 大模型通用工具类：统一处理模型名清洗与 Anthropic 端点构建
 *
 * 时间：2026/11/23
 * 作者：BitQuant
 */
public final class LlmModelUtil {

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
}
