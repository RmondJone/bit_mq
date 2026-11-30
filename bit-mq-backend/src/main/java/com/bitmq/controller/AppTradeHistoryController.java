package com.bitmq.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.bitmq.common.response.Result;
import com.bitmq.domain.dto.OrderHistoryParamDto;
import com.bitmq.domain.dto.OrderHistoryResponseDto;
import com.bitmq.domain.entity.TradeOrder;
import com.bitmq.exchange.factory.ExchangeGatewayFactory;
import com.bitmq.mapper.TradeOrderMapper;
import com.bitmq.strategy.service.ExchangeOrderSyncService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

@Tag(name = "历史开仓与平仓流水接口")
@RestController
@RequestMapping("/api/order")
@RequiredArgsConstructor
public class AppTradeHistoryController {

    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter DATE_TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final TradeOrderMapper tradeOrderMapper;
    private final ExchangeGatewayFactory gatewayFactory;
    private final ExchangeOrderSyncService exchangeOrderSyncService;

    @Operation(summary = "分页查询历史开仓和平仓明细记录")
    @PostMapping("/history")
    public Result<OrderHistoryResponseDto> queryHistory(@Valid @RequestBody OrderHistoryParamDto param) {
        try {
            exchangeOrderSyncService.syncOrdersIfNeeded(gatewayFactory.getLiveGateway(), false);
        } catch (Exception ignored) {
        }

        int pageNo = param.getPageNo() != null && param.getPageNo() > 0 ? param.getPageNo() : 1;
        int pageSize = param.getPageSize() != null && param.getPageSize() > 0 ? Math.min(param.getPageSize(), 200) : 20;

        Page<TradeOrder> page = new Page<>(pageNo, pageSize);
        LambdaQueryWrapper<TradeOrder> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(TradeOrder::getStatus, "FILLED");

        if (param.getSymbol() != null && !param.getSymbol().trim().isEmpty()) {
            String symbol = param.getSymbol().trim().toUpperCase();
            if (symbol.contains("%")) {
                wrapper.like(TradeOrder::getSymbol, symbol.replace("%", ""));
            } else {
                wrapper.eq(TradeOrder::getSymbol, symbol);
            }
        }

        if (param.getAction() != null && !param.getAction().trim().isEmpty()) {
            wrapper.eq(TradeOrder::getAction, param.getAction().trim().toUpperCase());
        }

        if (param.getPositionSide() != null && !param.getPositionSide().trim().isEmpty()) {
            wrapper.eq(TradeOrder::getPositionSide, param.getPositionSide().trim().toUpperCase());
        }

        LocalDateTime start = parseDateTime(param.getStartTime(), false);
        if (start != null) {
            wrapper.ge(TradeOrder::getCreateTime, start);
        }

        LocalDateTime end = parseDateTime(param.getEndTime(), true);
        if (end != null) {
            wrapper.le(TradeOrder::getCreateTime, end);
        }

        wrapper.orderByDesc(TradeOrder::getCreateTime).orderByDesc(TradeOrder::getId);

        Page<TradeOrder> resultPage = tradeOrderMapper.selectPage(page, wrapper);
        List<TradeOrder> records = resultPage.getRecords();
        fillMissingEntryPrices(records);

        OrderHistoryResponseDto dto = OrderHistoryResponseDto.builder()
                .list(records)
                .total(resultPage.getTotal())
                .pageNo(pageNo)
                .pageSize(pageSize)
                .build();

        return Result.success(dto);
    }

    private void fillMissingEntryPrices(List<TradeOrder> records) {
        if (records == null || records.isEmpty()) {
            return;
        }
        for (TradeOrder order : records) {
            if (order.getEntryPrice() != null) {
                continue;
            }
            if ("OPEN".equalsIgnoreCase(order.getAction())) {
                order.setEntryPrice(order.getPrice());
                continue;
            }
            if ("CLOSE".equalsIgnoreCase(order.getAction()) && order.getSymbol() != null) {
                LambdaQueryWrapper<TradeOrder> openWrapper = new LambdaQueryWrapper<TradeOrder>()
                        .eq(TradeOrder::getSymbol, order.getSymbol())
                        .eq(TradeOrder::getAction, "OPEN");
                if (order.getPositionSide() != null && !order.getPositionSide().isEmpty()) {
                    openWrapper.eq(TradeOrder::getPositionSide, order.getPositionSide());
                }
                if (order.getExchangeType() != null && !order.getExchangeType().isEmpty()) {
                    openWrapper.eq(TradeOrder::getExchangeType, order.getExchangeType());
                }
                if (order.getCreateTime() != null) {
                    openWrapper.le(TradeOrder::getCreateTime, order.getCreateTime());
                }
                openWrapper.orderByDesc(TradeOrder::getCreateTime).orderByDesc(TradeOrder::getId).last("LIMIT 1");
                TradeOrder matchedOpen = tradeOrderMapper.selectOne(openWrapper);
                if (matchedOpen != null) {
                    order.setEntryPrice(matchedOpen.getEntryPrice() != null ? matchedOpen.getEntryPrice() : matchedOpen.getPrice());
                }
            }
        }
    }

    private LocalDateTime parseDateTime(String timeStr, boolean isEnd) {
        if (timeStr == null || timeStr.trim().isEmpty()) {
            return null;
        }
        String s = timeStr.trim().replace("T", " ");
        try {
            if (s.length() == 10) {
                LocalDate date = LocalDate.parse(s, DATE_FORMATTER);
                return isEnd ? date.atTime(LocalTime.MAX) : date.atStartOfDay();
            }
            if (s.length() >= 19) {
                return LocalDateTime.parse(s.substring(0, 19), DATE_TIME_FORMATTER);
            }
        } catch (Exception ignored) {
        }
        return null;
    }
}
