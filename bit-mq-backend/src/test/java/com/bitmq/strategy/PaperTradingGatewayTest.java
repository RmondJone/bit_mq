package com.bitmq.strategy;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bitmq.domain.entity.ExchangeAccount;
import com.bitmq.domain.entity.TradingPosition;
import com.bitmq.exchange.gateway.PaperTradingGateway;
import com.bitmq.mapper.ExchangeAccountMapper;
import com.bitmq.mapper.TradingPositionMapper;
import com.bitmq.market.service.MarketDataService;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Collections;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

public class PaperTradingGatewayTest {

    private ExchangeAccountMapper exchangeAccountMapper;
    private TradingPositionMapper tradingPositionMapper;
    private MarketDataService marketDataService;
    private PaperTradingGateway gateway;

    @BeforeEach
    public void setup() {
        exchangeAccountMapper = Mockito.mock(ExchangeAccountMapper.class);
        tradingPositionMapper = Mockito.mock(TradingPositionMapper.class);
        marketDataService = Mockito.mock(MarketDataService.class);
        gateway = new PaperTradingGateway(exchangeAccountMapper, tradingPositionMapper, marketDataService);
    }

    @Test
    @DisplayName("测试可用保证金计算与自动自愈：严格等于钱包余额减去各持仓已占用保证金总和")
    public void testAvailableBalanceWithPositions() {
        ExchangeAccount mockAcc = new ExchangeAccount();
        mockAcc.setExchangeType("PAPER");
        mockAcc.setBalanceUsdt(new BigDecimal("9947.4102"));
        // 模拟先前错误的可用保证金缓存
        mockAcc.setAvailableBalanceUsdt(new BigDecimal("3211.4188"));

        when(exchangeAccountMapper.selectOne(any())).thenReturn(mockAcc);

        TradingPosition posEth = new TradingPosition();
        posEth.setSymbol("ETHUSDT");
        posEth.setSide("SHORT");
        posEth.setMarginAmount(new BigDecimal("4234.8100"));
        posEth.setStatus("OPEN");

        TradingPosition posSol = new TradingPosition();
        posSol.setSymbol("SOLUSDT");
        posSol.setSide("SHORT");
        posSol.setMarginAmount(new BigDecimal("5583.6100"));
        posSol.setStatus("OPEN");

        when(tradingPositionMapper.selectList(any())).thenReturn(Arrays.asList(posEth, posSol));

        BigDecimal available = gateway.getAvailableBalanceUsdt();

        // 9947.4102 - (4234.8100 + 5583.6100) = 9947.4102 - 9818.4200 = 128.9902
        Assertions.assertEquals(new BigDecimal("128.9902"), available);
        // 验证自动校准持久化字段
        Assertions.assertEquals(new BigDecimal("128.9902"), mockAcc.getAvailableBalanceUsdt());
    }

    @Test
    @DisplayName("测试总资产估值动态随标记价格波动：钱包静态余额 + 浮动未实现盈亏")
    public void testAccountBalanceDynamicWithMarkPrice() {
        ExchangeAccount mockAcc = new ExchangeAccount();
        mockAcc.setExchangeType("PAPER");
        mockAcc.setBalanceUsdt(new BigDecimal("9947.4102"));
        when(exchangeAccountMapper.selectOne(any())).thenReturn(mockAcc);

        TradingPosition posEth = new TradingPosition();
        posEth.setSymbol("ETHUSDT");
        posEth.setSide("SHORT");
        posEth.setEntryPrice(new BigDecimal("1682.4951"));
        posEth.setQuantity(new BigDecimal("10.0649"));
        posEth.setMarginAmount(new BigDecimal("4234.8100"));
        posEth.setStatus("OPEN");

        when(tradingPositionMapper.selectList(any())).thenReturn(Collections.singletonList(posEth));

        // 场景1：市价高于开仓价，空单浮亏: (1682.4951 - 1686.7100) * 10.0649 = -4.2149 * 10.0649 = -42.4231
        when(marketDataService.getCurrentPrice("ETHUSDT")).thenReturn(new BigDecimal("1686.7100"));
        BigDecimal totalBal1 = gateway.getAccountBalanceUsdt();
        // 9947.4102 - 42.4231 = 9904.9871 -> 9904.99
        Assertions.assertEquals(new BigDecimal("9904.99"), totalBal1);

        // 场景2：市价大幅下跌，空单盈利: (1682.4951 - 1600.0000) * 10.0649 = +830.3049
        when(marketDataService.getCurrentPrice("ETHUSDT")).thenReturn(new BigDecimal("1600.0000"));
        BigDecimal totalBal2 = gateway.getAccountBalanceUsdt();
        Assertions.assertEquals(new BigDecimal("10777.72"), totalBal2);

        // 验证总资产估值在行情变动时发生实时动态波动，而非停留在静态 9947.41
        Assertions.assertNotEquals(totalBal1, totalBal2);
    }
}
