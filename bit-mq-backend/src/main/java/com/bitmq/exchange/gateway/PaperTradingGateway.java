package com.bitmq.exchange.gateway;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bitmq.domain.entity.ExchangeAccount;
import com.bitmq.domain.entity.TradingPosition;
import com.bitmq.exchange.model.ExchangeOrderParam;
import com.bitmq.exchange.model.ExchangeOrderResult;
import com.bitmq.exchange.model.ExchangePositionInfo;
import com.bitmq.mapper.ExchangeAccountMapper;
import com.bitmq.mapper.TradingPositionMapper;
import com.bitmq.market.service.MarketDataService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Service("paperTradingGateway")
@RequiredArgsConstructor(onConstructor_ = {@Lazy})
public class PaperTradingGateway implements ExchangeGateway {

    private final ExchangeAccountMapper exchangeAccountMapper;
    private final TradingPositionMapper tradingPositionMapper;
    private final MarketDataService marketDataService;

    private static final BigDecimal DEFAULT_SLIPPAGE = new BigDecimal("0.0003"); // 0.03% 模拟滑点
    private static final BigDecimal TAKER_FEE_RATE = new BigDecimal("0.0005");   // 0.05% Taker 手续费

    private final ConcurrentHashMap<String, ExchangePositionInfo> virtualPositions = new ConcurrentHashMap<>();

    @Override
    public String getExchangeType() {
        return "PAPER";
    }

    @Override
    public BigDecimal getAccountBalanceUsdt() {
        ExchangeAccount acc = getPaperAccount();
        return acc != null ? acc.getBalanceUsdt() : new BigDecimal("10000.00");
    }

    @Override
    public BigDecimal getAvailableBalanceUsdt() {
        ExchangeAccount acc = getPaperAccount();
        return acc != null ? acc.getAvailableBalanceUsdt() : new BigDecimal("10000.00");
    }

    public synchronized void resetBalance(BigDecimal amount) {
        ExchangeAccount acc = getPaperAccount();
        if (acc != null) {
            acc.setBalanceUsdt(amount);
            acc.setAvailableBalanceUsdt(amount);
            exchangeAccountMapper.updateById(acc);
        }
        virtualPositions.clear();
        log.info("模拟仓资金重置成功: {} USDT", amount);
    }

    @Override
    public ExchangePositionInfo getPosition(String symbol) {
        ExchangePositionInfo pos = virtualPositions.get(symbol);
        if (pos == null) {
            return null;
        }
        BigDecimal currentPrice = getLatestPrice(symbol);
        updatePositionPnL(pos, currentPrice);
        return pos;
    }

    @Override
    public List<ExchangePositionInfo> getAllPositions() {
        List<ExchangePositionInfo> list = new ArrayList<>();
        for (String sym : virtualPositions.keySet()) {
            ExchangePositionInfo p = getPosition(sym);
            if (p != null && p.getQuantity().compareTo(BigDecimal.ZERO) > 0) {
                list.add(p);
            }
        }
        return list;
    }

    @Override
    public synchronized ExchangeOrderResult placeOrder(ExchangeOrderParam param) {
        String symbol = param.getSymbol();
        BigDecimal marketPrice = getLatestPrice(symbol);
        if (marketPrice == null || marketPrice.compareTo(BigDecimal.ZERO) <= 0) {
            return ExchangeOrderResult.builder().success(false).errorMessage("无法获取币种 " + symbol + " 的最新市场行情").build();
        }

        boolean isBuy = "BUY".equalsIgnoreCase(param.getSide());
        BigDecimal slippageFactor = isBuy ? BigDecimal.ONE.add(DEFAULT_SLIPPAGE) : BigDecimal.ONE.subtract(DEFAULT_SLIPPAGE);
        BigDecimal executedPrice = marketPrice.multiply(slippageFactor).setScale(4, RoundingMode.HALF_UP);
        BigDecimal executedQty = param.getQuantity();
        BigDecimal cumQuote = executedPrice.multiply(executedQty).setScale(4, RoundingMode.HALF_UP);
        BigDecimal fee = cumQuote.multiply(TAKER_FEE_RATE).setScale(4, RoundingMode.HALF_UP);

        String orderId = "PAPER_" + UUID.randomUUID().toString().substring(0, 8);

        ExchangeAccount acc = getPaperAccount();
        if (acc == null) {
            return ExchangeOrderResult.builder().success(false).errorMessage("模拟账户未初始化").build();
        }

        if ("OPEN".equalsIgnoreCase(param.getAction())) {
            // 开仓
            int leverage = 5;
            BigDecimal marginRequired = cumQuote.divide(BigDecimal.valueOf(leverage), 4, RoundingMode.HALF_UP);

            if (acc.getAvailableBalanceUsdt().compareTo(marginRequired.add(fee)) < 0) {
                return ExchangeOrderResult.builder().success(false).errorMessage("模拟仓可用资金不足").build();
            }

            acc.setAvailableBalanceUsdt(acc.getAvailableBalanceUsdt().subtract(marginRequired).subtract(fee));
            acc.setBalanceUsdt(acc.getBalanceUsdt().subtract(fee));
            exchangeAccountMapper.updateById(acc);

            String side = "BUY".equalsIgnoreCase(param.getSide()) ? "LONG" : "SHORT";
            BigDecimal liqPrice = calculateLiquidationPrice(executedPrice, side, leverage);

            ExchangePositionInfo position = ExchangePositionInfo.builder()
                    .exchangeType("PAPER")
                    .symbol(symbol)
                    .side(side)
                    .entryPrice(executedPrice)
                    .markPrice(executedPrice)
                    .quantity(executedQty)
                    .marginAmount(marginRequired)
                    .leverage(leverage)
                    .liquidationPrice(liqPrice)
                    .unrealizedPnl(BigDecimal.ZERO)
                    .unrealizedPnlPct(BigDecimal.ZERO)
                    .build();

            virtualPositions.put(symbol, position);
            log.info("模拟仓成功开仓: symbol={}, side={}, qty={}, entryPrice={}", symbol, side, executedQty, executedPrice);

            return ExchangeOrderResult.builder()
                    .orderId(orderId)
                    .clientOrderId(param.getClientOrderId())
                    .symbol(symbol)
                    .avgPrice(executedPrice)
                    .executedQty(executedQty)
                    .cumQuote(cumQuote)
                    .fee(fee)
                    .realizedPnl(BigDecimal.ZERO)
                    .status("FILLED")
                    .success(true)
                    .build();

        } else {
            // 平仓
            ExchangePositionInfo existing = virtualPositions.get(symbol);
            if (existing == null || existing.getQuantity().compareTo(BigDecimal.ZERO) <= 0) {
                return ExchangeOrderResult.builder().success(false).errorMessage("无此币种持仓，无法平仓").build();
            }

            BigDecimal grossPnl;
            if ("LONG".equalsIgnoreCase(existing.getSide())) {
                grossPnl = executedPrice.subtract(existing.getEntryPrice()).multiply(existing.getQuantity());
            } else {
                grossPnl = existing.getEntryPrice().subtract(executedPrice).multiply(existing.getQuantity());
            }
            grossPnl = grossPnl.setScale(4, RoundingMode.HALF_UP);
            BigDecimal netPnl = grossPnl.subtract(fee).setScale(4, RoundingMode.HALF_UP);

            // 归还保证金并结算盈亏
            acc.setAvailableBalanceUsdt(acc.getAvailableBalanceUsdt().add(existing.getMarginAmount()).add(netPnl));
            acc.setBalanceUsdt(acc.getBalanceUsdt().add(netPnl));
            exchangeAccountMapper.updateById(acc);

            virtualPositions.remove(symbol);
            log.info("模拟仓成功平仓: symbol={}, exitPrice={}, grossPnl={}, closeFee={}, netPnl={}",
                    symbol, executedPrice, grossPnl, fee, netPnl);

            return ExchangeOrderResult.builder()
                    .orderId(orderId)
                    .clientOrderId(param.getClientOrderId())
                    .symbol(symbol)
                    .avgPrice(executedPrice)
                    .executedQty(executedQty)
                    .cumQuote(cumQuote)
                    .fee(fee)
                    .realizedPnl(grossPnl)
                    .netRealizedPnl(netPnl)
                    .status("FILLED")
                    .success(true)
                    .build();
        }
    }

    @Override
    public boolean cancelOrder(String symbol, String orderId) {
        return true;
    }

    @Override
    public boolean setLeverage(String symbol, int leverage) {
        return true;
    }

    @Override
    public boolean setMarginMode(String symbol, String marginMode) {
        return true;
    }

    @Override
    public BigDecimal getLatestPrice(String symbol) {
        try {
            if (marketDataService != null) {
                BigDecimal p = marketDataService.getCurrentPrice(symbol);
                if (p != null && p.compareTo(BigDecimal.ZERO) > 0) {
                    return p;
                }
            }
        } catch (Exception ignored) {
        }
        return BigDecimal.ZERO;
    }

    private void updatePositionPnL(ExchangePositionInfo pos, BigDecimal currentPrice) {
        pos.setMarkPrice(currentPrice);
        BigDecimal pnl;
        if ("LONG".equalsIgnoreCase(pos.getSide())) {
            pnl = currentPrice.subtract(pos.getEntryPrice()).multiply(pos.getQuantity());
        } else {
            pnl = pos.getEntryPrice().subtract(currentPrice).multiply(pos.getQuantity());
        }
        pos.setUnrealizedPnl(pnl.setScale(4, RoundingMode.HALF_UP));
        if (pos.getMarginAmount().compareTo(BigDecimal.ZERO) > 0) {
            BigDecimal roi = pnl.divide(pos.getMarginAmount(), 4, RoundingMode.HALF_UP);
            pos.setUnrealizedPnlPct(roi);
        }
    }

    private BigDecimal calculateLiquidationPrice(BigDecimal entryPrice, String side, int leverage) {
        BigDecimal mmr = new BigDecimal("0.005"); // 0.5% 维持保证金率
        BigDecimal levRatio = BigDecimal.ONE.divide(BigDecimal.valueOf(leverage), 4, RoundingMode.HALF_UP);
        if ("LONG".equalsIgnoreCase(side)) {
            return entryPrice.multiply(BigDecimal.ONE.subtract(levRatio).add(mmr)).setScale(4, RoundingMode.HALF_UP);
        } else {
            return entryPrice.multiply(BigDecimal.ONE.add(levRatio).subtract(mmr)).setScale(4, RoundingMode.HALF_UP);
        }
    }

    private ExchangeAccount getPaperAccount() {
        return exchangeAccountMapper.selectOne(
                new LambdaQueryWrapper<ExchangeAccount>().eq(ExchangeAccount::getExchangeType, "PAPER")
        );
    }
}
