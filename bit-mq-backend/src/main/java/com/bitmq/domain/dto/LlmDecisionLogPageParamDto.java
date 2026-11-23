package com.bitmq.domain.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Data
@Schema(description = "大模型量化决策日志多条件分页查询入参 DTO")
public class LlmDecisionLogPageParamDto {

    @Schema(description = "币种过滤 (如 BTCUSDT)，为空则查全部", example = "BTCUSDT")
    private String symbol;

    @Schema(description = "决策动作过滤: BUY_LONG, SELL_SHORT, HOLD, CLOSE，为空查全部", example = "BUY_LONG")
    private String decision;

    @Schema(description = "开始时间 (yyyy-MM-dd HH:mm:ss 或 yyyy-MM-dd)", example = "2026-11-01 00:00:00")
    private String startTime;

    @Schema(description = "结束时间 (yyyy-MM-dd HH:mm:ss 或 yyyy-MM-dd)", example = "2026-11-23 23:59:59")
    private String endTime;

    @Schema(description = "当前页码 (从1开始)", example = "1")
    private Integer pageNo = 1;

    @Schema(description = "每页条数", example = "10")
    private Integer pageSize = 10;
}
