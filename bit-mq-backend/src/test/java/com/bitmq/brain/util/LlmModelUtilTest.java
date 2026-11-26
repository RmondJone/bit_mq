package com.bitmq.brain.util;

import com.bitmq.brain.dto.LlmDecisionDto;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LlmModelUtilTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void shouldExtractTextAfterThinkingBlockInAnthropicResponse() throws Exception {
        String raw = """
                {
                  "id": "msg_1",
                  "type": "message",
                  "content": [
                    {"type": "thinking", "thinking": "internal analysis..."},
                    {"type": "text", "text": "{\\"decision\\":\\"BUY_LONG\\",\\"targetSymbol\\":\\"BNBUSDT\\",\\"confidence\\":76,\\"suggestedLeverage\\":3,\\"marketRegime\\":\\"TRENDING_UP\\",\\"reasoning\\":\\"多周期共振\\",\\"riskWarning\\":\\"注意562.7阻力\\"}"}
                  ],
                  "stop_reason": "end_turn"
                }
                """;
        JsonNode root = objectMapper.readTree(raw);
        String content = LlmModelUtil.extractAnthropicText(root);

        LlmDecisionDto dto = LlmModelUtil.parseDecisionResponse(
                objectMapper, content, "MINIMAX", "MiniMax-M3.1-Flash", "BNBUSDT", 75, "风控"
        );
        assertNotNull(dto);
        assertEquals("BUY_LONG", dto.getDecision());
        assertEquals("BNBUSDT", dto.getTargetSymbol());
        assertEquals(76, dto.getConfidence());
        assertEquals(3, dto.getSuggestedLeverage());
    }

    @Test
    void shouldReturnEmptyWhenAnthropicResponseContainsOnlyThinkingBlock() throws Exception {
        String raw = """
                {
                  "id": "msg_2",
                  "content": [
                    {"type": "thinking", "thinking": "truncated due to max_tokens"}
                  ],
                  "stop_reason": "max_tokens"
                }
                """;
        JsonNode root = objectMapper.readTree(raw);
        assertTrue(LlmModelUtil.extractAnthropicText(root).isEmpty());
    }

    @Test
    void shouldSkipThoughtPartInGeminiResponse() throws Exception {
        String raw = """
                {
                  "candidates": [
                    {
                      "content": {
                        "parts": [
                          {"thought": true, "text": "chain of thought"},
                          {"text": "{\\"decision\\":\\"SELL_SHORT\\",\\"targetSymbol\\":\\"BTCUSDT\\",\\"confidence\\":81,\\"suggestedLeverage\\":4,\\"marketRegime\\":\\"TRENDING_DOWN\\",\\"reasoning\\":\\"空头共振\\",\\"riskWarning\\":\\"防反抽\\"}"}
                        ]
                      }
                    }
                  ]
                }
                """;
        JsonNode root = objectMapper.readTree(raw);
        String content = LlmModelUtil.extractGeminiText(root);
        LlmDecisionDto dto = LlmModelUtil.parseDecisionResponse(
                objectMapper, content, "GEMINI", "gemini-2.5-pro", "BTCUSDT", 75, "风控"
        );
        assertNotNull(dto);
        assertEquals("SELL_SHORT", dto.getDecision());
        assertEquals(81, dto.getConfidence());
    }
}
