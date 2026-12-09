package com.bitmq.domain.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "影子决策汇总统计响应")
public class ShadowSummaryResponseDto implements Serializable {

    private static final long serialVersionUID = 1L;

    @Schema(description = "统计样本总数")
    private Long total;

    @Schema(description = "做多决策数")
    private Long buyLongCount;

    @Schema(description = "做空决策数")
    private Long sellShortCount;

    @Schema(description = "HOLD/CLOSE 决策数")
    private Long holdCount;

    @Schema(description = "方向性决策中旧 0.5% 门槛放行数")
    private Long oldSpacePassCount;

    @Schema(description = "方向性决策中新动态门槛放行数")
    private Long newSpacePassCount;

    @Schema(description = "方向性决策中综合门禁放行数")
    private Long overallPassCount;

    @Schema(description = "已完成 1h/4h/24h 全部回填的样本数")
    private Long evaluatedCount;

    @Schema(description = "方向性决策总数 (BUY_LONG/SELL_SHORT)，准确率统计口径")
    private Long directionalCount;

    @Schema(description = "方向性决策中已回填 1h 收益的样本数")
    private Long evaluated1hCount;

    @Schema(description = "方向性决策中已回填 4h 收益的样本数")
    private Long evaluated4hCount;

    @Schema(description = "方向性决策中已回填 24h 收益的样本数")
    private Long evaluated24hCount;

    @Schema(description = "被新门槛额外拦截的方向性决策数 (旧放行、新拦截)")
    private Long blockedByNewGateCount;

    @Schema(description = "被新门槛额外拦截样本的 1h 平均方向收益 (%)")
    private Double blockedAvgForward1hPct;

    @Schema(description = "被新门槛额外拦截样本的 4h 平均方向收益 (%)")
    private Double blockedAvgForward4hPct;

    @Schema(description = "被新门槛额外拦截样本的 24h 平均方向收益 (%)")
    private Double blockedAvgForward24hPct;

    @Schema(description = "新门槛放行样本的 1h 平均方向收益 (%)")
    private Double allowedAvgForward1hPct;

    @Schema(description = "新门槛放行样本的 4h 平均方向收益 (%)")
    private Double allowedAvgForward4hPct;

    @Schema(description = "新门槛放行样本的 24h 平均方向收益 (%)")
    private Double allowedAvgForward24hPct;

    @Schema(description = "方向性决策 1h 方向准确率 (%)")
    private Double accuracy1hPct;

    @Schema(description = "方向性决策 4h 方向准确率 (%)")
    private Double accuracy4hPct;

    @Schema(description = "方向性决策 24h 方向准确率 (%)")
    private Double accuracy24hPct;

    @Schema(description = "全部方向性决策 1h 平均方向收益 (%)")
    private Double avgForward1hPct;

    @Schema(description = "全部方向性决策 4h 平均方向收益 (%)")
    private Double avgForward4hPct;

    @Schema(description = "全部方向性决策 24h 平均方向收益 (%)")
    private Double avgForward24hPct;

    @Schema(description = "做多决策 1h 方向准确率 (%)")
    private Double buyLongAccuracy1hPct;

    @Schema(description = "做多决策 4h 方向准确率 (%)")
    private Double buyLongAccuracy4hPct;

    @Schema(description = "做多决策 24h 方向准确率 (%)")
    private Double buyLongAccuracy24hPct;

    @Schema(description = "做空决策 1h 方向准确率 (%)")
    private Double sellShortAccuracy1hPct;

    @Schema(description = "做空决策 4h 方向准确率 (%)")
    private Double sellShortAccuracy4hPct;

    @Schema(description = "做空决策 24h 方向准确率 (%)")
    private Double sellShortAccuracy24hPct;
}
