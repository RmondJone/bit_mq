package com.bitmq.domain.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Data
@Schema(description = "历史订单分页查询入参 DTO")
public class OrderHistoryParamDto {

    @Schema(description = "交易对过滤，空则查全部", example = "BTCUSDT")
    private String symbol;

    @Schema(description = "动作过滤: OPEN(开仓), CLOSE(平仓)，为空查全部", example = "CLOSE")
    private String action;

    @Schema(description = "持仓方向过滤: LONG(做多), SHORT(做空)，为空查全部", example = "LONG")
    private String positionSide;

    @Schema(description = "开始时间 (yyyy-MM-dd HH:mm:ss 或 yyyy-MM-dd)", example = "2026-11-01 00:00:00")
    private String startTime;

    @Schema(description = "结束时间 (yyyy-MM-dd HH:mm:ss 或 yyyy-MM-dd)", example = "2026-11-25 23:59:59")
    private String endTime;

    @Schema(description = "当前页码", example = "1")
    private Integer pageNo = 1;

    @Schema(description = "每页条数", example = "20")
    private Integer pageSize = 20;
}
