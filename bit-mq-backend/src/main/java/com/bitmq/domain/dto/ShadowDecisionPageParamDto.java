package com.bitmq.domain.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Data
@Schema(description = "LLM 影子决策多条件分页查询入参 DTO")
public class ShadowDecisionPageParamDto {

    @Schema(description = "币种过滤 (如 BTCUSDT)，为空则查全部", example = "BTCUSDT")
    private String symbol;

    @Schema(description = "决策方向过滤: BUY_LONG, SELL_SHORT, HOLD, CLOSE，为空按 directionalOnly 处理", example = "BUY_LONG")
    private String decision;

    @Schema(description = "是否仅查询方向性决策 (BUY_LONG/SELL_SHORT)，默认 true", example = "true")
    private Boolean directionalOnly = true;

    @Schema(description = "综合门禁是否放行过滤: 1-放行, 0-拦截, 为空查全部", example = "1")
    private Integer overallPass;

    @Schema(description = "开始时间 (yyyy-MM-dd HH:mm:ss 或 yyyy-MM-dd)", example = "2026-11-01 00:00:00")
    private String startTime;

    @Schema(description = "结束时间 (yyyy-MM-dd HH:mm:ss 或 yyyy-MM-dd)", example = "2026-12-09 23:59:59")
    private String endTime;

    @Schema(description = "当前页码 (从1开始)", example = "1")
    private Integer pageNo = 1;

    @Schema(description = "每页条数 (最大 200)", example = "20")
    private Integer pageSize = 20;
}
