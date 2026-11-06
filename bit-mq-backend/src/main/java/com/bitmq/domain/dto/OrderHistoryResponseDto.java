package com.bitmq.domain.dto;

import com.bitmq.domain.entity.TradeOrder;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "历史订单分页响应 DTO")
public class OrderHistoryResponseDto {

    @Schema(description = "订单列表记录")
    private List<TradeOrder> list;

    @Schema(description = "总记录数")
    private long total;

    @Schema(description = "当前页码")
    private int pageNo;

    @Schema(description = "每页条数")
    private int pageSize;
}
