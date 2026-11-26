package com.bitmq.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

@Data
@TableName("t_llm_decision_log")
@Schema(description = "大模型决策日志实体")
public class LlmDecisionLog implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    @Schema(description = "主键ID")
    private Long id;

    @Schema(description = "大模型服务商: DEEPSEEK, OPENAI, CLAUDE, GEMINI")
    private String provider;

    @Schema(description = "模型名称")
    private String modelName;

    @Schema(description = "决策分析币种")
    private String symbol;

    @Schema(description = "输入指标盘口快照 JSON")
    private String marketContextJson;

    @Schema(description = "决策动作: BUY_LONG, SELL_SHORT, HOLD, CLOSE")
    private String decision;

    @Schema(description = "置信度评分 (0-100)")
    private Integer confidence;

    @Schema(description = "大模型推演分析原因")
    private String reasoning;

    @Schema(description = "大模型风险提示")
    private String riskWarning;

    @Schema(description = "是否通过风控门禁: 1-放行, 0-拦截")
    private Integer passedRiskGuard;

    @Schema(description = "拦截原因说明")
    private String riskInterceptReason;

    @Schema(description = "发送给LLM的完整提示词")
    private String llmPrompt;

    @Schema(description = "LLM分析的原始返回内容")
    private String llmRawResponse;

    @Schema(description = "推理耗时毫秒")
    private Long latencyMs;

    @Schema(description = "决策时间")
    private LocalDateTime createTime;
}
