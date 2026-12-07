package com.bitmq.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("t_llm_shadow_decision")
@Schema(description = "LLM 决策影子评估实体")
public class LlmShadowDecision implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    @Schema(description = "主键ID")
    private Long id;

    @Schema(description = "模型/引擎标识")
    private String provider;

    @Schema(description = "目标币种")
    private String symbol;

    @Schema(description = "决策动作: BUY_LONG, SELL_SHORT, HOLD, CLOSE")
    private String decision;

    @Schema(description = "决策置信度")
    private Integer confidence;

    @Schema(description = "双模型最低置信度 (单模型同 confidence)")
    private Integer minConfidence;

    @Schema(description = "市场体制")
    private String marketRegime;

    @Schema(description = "决策时价格")
    private BigDecimal decisionPrice;

    @Schema(description = "1h ATR(14)")
    private BigDecimal atr;

    @Schema(description = "决策时杠杆")
    private Integer leverage;

    @Schema(description = "面板硬止损比例 (保证金口径)")
    private BigDecimal hardStopPct;

    @Schema(description = "止损价距 (价格比例)")
    private BigDecimal stopPricePct;

    @Schema(description = "旧空间门槛 0.5%")
    private BigDecimal oldRequiredSpacePct;

    @Schema(description = "新动态空间门槛")
    private BigDecimal newRequiredSpacePct;

    @Schema(description = "距最近[强]阻击位距离, -1=无")
    private BigDecimal nearestStrongDistPct;

    @Schema(description = "旧 0.5% 门槛是否放行: 1-是, 0-否")
    private Integer oldSpacePass;

    @Schema(description = "新动态门槛是否放行: 1-是, 0-否")
    private Integer newSpacePass;

    @Schema(description = "置信度门禁是否通过: 1-是, 0-否")
    private Integer confidencePass;

    @Schema(description = "体制门禁是否通过: 1-是, 0-否")
    private Integer regimePass;

    @Schema(description = "综合门禁是否放行: 1-是, 0-否")
    private Integer overallPass;

    @Schema(description = "拦截原因")
    private String interceptReason;

    @Schema(description = "模型推演理由")
    private String reasoning;

    @Schema(description = "风险提示")
    private String riskWarning;

    @Schema(description = "完整提示词")
    private String prompt;

    @Schema(description = "原始返回")
    private String rawResponse;

    @Schema(description = "多周期行情快照 JSON")
    private String marketContextJson;

    @Schema(description = "推演耗时毫秒")
    private Long latencyMs;

    @Schema(description = "1h 后方向收益 (比例, 空头已取正)")
    @TableField("forward_1h_pct")
    private BigDecimal forward1hPct;

    @Schema(description = "4h 后方向收益")
    @TableField("forward_4h_pct")
    private BigDecimal forward4hPct;

    @Schema(description = "24h 后方向收益")
    @TableField("forward_24h_pct")
    private BigDecimal forward24hPct;

    @Schema(description = "1h 方向是否正确: 1-是, 0-否")
    @TableField("correct_1h")
    private Integer correct1h;

    @Schema(description = "4h 方向是否正确: 1-是, 0-否")
    @TableField("correct_4h")
    private Integer correct4h;

    @Schema(description = "24h 方向是否正确: 1-是, 0-否")
    @TableField("correct_24h")
    private Integer correct24h;

    @Schema(description = "影子评估完成时间")
    private LocalDateTime evaluatedTime;

    @Schema(description = "决策时间")
    private LocalDateTime createTime;
}
