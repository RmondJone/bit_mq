package com.bitmq.domain.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Data
@Schema(description = "历史订单分页查询入参 DTO")
public class OrderHistoryParamDto {

    @Schema(description = "交易对过滤，空则查全部", example = "BTCUSDT")
    private String symbol;

    @Schema(description = "模式过滤: 1 模拟仓, 0 实盘, 空则查全部", example = "1")
    private Integer isPaper;

    @Schema(description = "当前页码", example = "1")
    private Integer pageNo = 1;

    @Schema(description = "每页条数", example = "20")
    private Integer pageSize = 20;
}
