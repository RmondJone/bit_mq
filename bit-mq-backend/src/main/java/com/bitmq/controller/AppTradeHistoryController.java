package com.bitmq.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.bitmq.common.response.Result;
import com.bitmq.domain.dto.OrderHistoryParamDto;
import com.bitmq.domain.dto.OrderHistoryResponseDto;
import com.bitmq.domain.entity.TradeOrder;
import com.bitmq.mapper.TradeOrderMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "历史开仓与平仓流水接口")
@RestController
@RequestMapping("/api/order")
@RequiredArgsConstructor
public class AppTradeHistoryController {

    private final TradeOrderMapper tradeOrderMapper;

    @Operation(summary = "分页查询历史开仓和平仓明细记录")
    @PostMapping("/history")
    public Result<OrderHistoryResponseDto> queryHistory(@RequestBody OrderHistoryParamDto param) {
        int pageNo = param.getPageNo() != null ? param.getPageNo() : 1;
        int pageSize = param.getPageSize() != null ? param.getPageSize() : 20;

        Page<TradeOrder> page = new Page<>(pageNo, pageSize);
        LambdaQueryWrapper<TradeOrder> wrapper = new LambdaQueryWrapper<>();

        if (param.getSymbol() != null && !param.getSymbol().trim().isEmpty()) {
            wrapper.like(TradeOrder::getSymbol, param.getSymbol().trim().toUpperCase());
        }
        if (param.getIsPaper() != null) {
            wrapper.eq(TradeOrder::getIsPaper, param.getIsPaper());
        }
        wrapper.orderByDesc(TradeOrder::getCreateTime);

        Page<TradeOrder> resultPage = tradeOrderMapper.selectPage(page, wrapper);

        OrderHistoryResponseDto dto = OrderHistoryResponseDto.builder()
                .list(resultPage.getRecords())
                .total(resultPage.getTotal())
                .pageNo(pageNo)
                .pageSize(pageSize)
                .build();

        return Result.success(dto);
    }
}
