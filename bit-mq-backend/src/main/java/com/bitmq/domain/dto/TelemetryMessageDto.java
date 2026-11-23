package com.bitmq.domain.dto;

import com.bitmq.market.model.MarketSnapshot;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "WebSocket 实时遥测消息 DTO")
public class TelemetryMessageDto {

    @Schema(description = "消息类型: TELEMETRY_TICK, POSITION_CHANGE, ALERT")
    private String type;

    @Schema(description = "消息时间戳")
    private long timestamp;

    @Schema(description = "策略综合状态")
    private StrategyStatusResponseDto status;

    @Schema(description = "当前持仓快照 (若无持仓则为空，多持仓时为主持仓)")
    private LivePositionResponseDto position;

    @Schema(description = "当前全部活动持仓列表 (支持多持仓模式)")
    private List<LivePositionResponseDto> positions;

    @Schema(description = "当前币种市场行情切片")
    private MarketSnapshot marketSnapshot;

    @Schema(description = "最新大模型量化决策")
    private String latestLlmDecision;

    @Schema(description = "大模型决策置信度")
    private Integer llmConfidence;

    @Schema(description = "最新大模型推演核心原因与思维链")
    private String latestLlmReasoning;

    @Schema(description = "当前驱动的大模型提供商或组合标识")
    private String latestLlmProvider;

    @Schema(description = "当前决策模型名称")
    private String latestLlmModelName;

    @Schema(description = "最新决策分析币种")
    private String latestLlmSymbol;

    @Schema(description = "最新决策是否通过风控门禁: 1-放行, 0-拦截")
    private Integer latestLlmPassed;

    @Schema(description = "最新决策风险提示")
    private String latestLlmRiskWarning;

    @Schema(description = "最新决策生成时间 (格式化字符串)")
    private String latestLlmTime;
}
