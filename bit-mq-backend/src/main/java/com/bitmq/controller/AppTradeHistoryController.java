package com.bitmq.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.bitmq.common.response.Result;
import com.bitmq.domain.dto.CostSummaryResponseDto;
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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.function.Function;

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

    @Operation(summary = "查询交易成本与换手汇总（只统计已平仓订单）")
    @GetMapping("/cost-summary")
    public Result<CostSummaryResponseDto> costSummary(@RequestParam(defaultValue = "5000") int limit,
                                                      @RequestParam(defaultValue = "7") int days) {
        int size = Math.max(1, Math.min(10000, limit));
        int windowDays = Math.max(0, Math.min(3650, days));
        LambdaQueryWrapper<TradeOrder> wrapper = new LambdaQueryWrapper<TradeOrder>()
                .eq(TradeOrder::getAction, "CLOSE")
                .eq(TradeOrder::getStatus, "FILLED");
        if (windowDays > 0) {
            wrapper.ge(TradeOrder::getCreateTime, LocalDateTime.now().minusDays(windowDays));
        }
        wrapper.orderByDesc(TradeOrder::getCreateTime).last("LIMIT " + size);
        List<TradeOrder> orders = tradeOrderMapper.selectList(wrapper);
        return Result.success(buildCostSummary(orders, windowDays));
    }

    private CostSummaryResponseDto buildCostSummary(List<TradeOrder> orders, int windowDays) {
        List<TradeOrder> rows = orders != null ? orders : List.of();
        int n = rows.size();
        BigDecimal gross = sumField(rows, TradeOrder::getRealizedPnl);
        BigDecimal fee = sumField(rows, TradeOrder::getFee);
        BigDecimal funding = sumField(rows, TradeOrder::getFundingFee);
        BigDecimal net = sumField(rows, TradeOrder::getNetRealizedPnl);
        BigDecimal notional = sumNotional(rows);
        BigDecimal absGross = gross.abs();

        long winCount = 0;
        BigDecimal winSum = BigDecimal.ZERO;
        BigDecimal lossSum = BigDecimal.ZERO;
        for (TradeOrder order : rows) {
            BigDecimal pnl = order.getNetRealizedPnl();
            if (pnl == null) {
                continue;
            }
            if (pnl.compareTo(BigDecimal.ZERO) > 0) {
                winCount++;
                winSum = winSum.add(pnl);
            } else {
                lossSum = lossSum.add(pnl.abs());
            }
        }

        BigDecimal avgFee = n > 0 ? fee.divide(BigDecimal.valueOf(n), 4, RoundingMode.HALF_UP) : BigDecimal.ZERO;
        BigDecimal avgFunding = n > 0 ? funding.divide(BigDecimal.valueOf(n), 4, RoundingMode.HALF_UP) : BigDecimal.ZERO;
        BigDecimal avgNet = n > 0 ? net.divide(BigDecimal.valueOf(n), 4, RoundingMode.HALF_UP) : BigDecimal.ZERO;
        Double winRate = n > 0 ? (double) winCount / n * 100.0 : null;
        Double profitFactor = lossSum.compareTo(BigDecimal.ZERO) > 0
                ? winSum.divide(lossSum, 4, RoundingMode.HALF_UP).doubleValue() : null;

        return CostSummaryResponseDto.builder()
                .totalClosedTrades((long) n)
                .windowDays(windowDays)
                .totalNotional(notional)
                .totalGrossPnl(gross)
                .totalFee(fee)
                .totalFundingFee(funding)
                .totalNetPnl(net)
                .feeToGrossPct(percentage(fee, absGross))
                .feeToNotionalPct(percentage(fee, notional))
                .fundingToGrossPct(percentage(funding, absGross))
                .netToGrossPct(percentage(net, absGross))
                .avgFeePerTrade(avgFee)
                .avgFundingPerTrade(avgFunding)
                .avgNetPnlPerTrade(avgNet)
                .winRatePct(winRate)
                .profitFactor(profitFactor)
                .build();
    }

    private BigDecimal sumNotional(List<TradeOrder> rows) {
        BigDecimal sum = BigDecimal.ZERO;
        for (TradeOrder order : rows) {
            if (order.getPrice() != null && order.getQuantity() != null) {
                sum = sum.add(order.getPrice().multiply(order.getQuantity()));
            }
        }
        return sum.setScale(2, RoundingMode.HALF_UP);
    }

    private BigDecimal sumField(List<TradeOrder> rows, Function<TradeOrder, BigDecimal> getter) {
        BigDecimal sum = BigDecimal.ZERO;
        for (TradeOrder order : rows) {
            BigDecimal value = getter.apply(order);
            if (value != null) {
                sum = sum.add(value);
            }
        }
        return sum;
    }

    private Double percentage(BigDecimal numerator, BigDecimal denominator) {
        if (denominator == null || denominator.compareTo(BigDecimal.ZERO) <= 0) {
            return null;
        }
        return numerator.divide(denominator, 6, RoundingMode.HALF_UP).doubleValue() * 100.0;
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
