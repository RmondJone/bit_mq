package com.bitmq.market;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bitmq.domain.entity.TradingPosition;
import com.bitmq.mapper.TradingPositionMapper;
import com.bitmq.market.indicator.TechnicalIndicatorCalculator;
import com.bitmq.market.service.MarketDataService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;

public class MarketDataServiceTest {

    private MarketDataService marketDataService;
    private TradingPositionMapper tradingPositionMapper;

    @BeforeEach
    public void setup() {
        TechnicalIndicatorCalculator calculator = new TechnicalIndicatorCalculator();
        ObjectMapper objectMapper = new ObjectMapper();
        tradingPositionMapper = Mockito.mock(TradingPositionMapper.class);
        marketDataService = new MarketDataService(calculator, objectMapper, tradingPositionMapper);
    }

    @Test
    @DisplayName("测试KORUUSDT按需拉取真实OKX行情，绝不脱钩返回10.00")
    public void testKoruRealPriceFetch() {
        BigDecimal price = marketDataService.getCurrentPrice("KORUUSDT");
        Assertions.assertNotNull(price);
        Assertions.assertTrue(price.compareTo(BigDecimal.ZERO) > 0, "KORUUSDT 市场价格应该大于0");
        // 确保价格不是被粗暴写死的 10.00
        Assertions.assertNotEquals(0, new BigDecimal("10.0000").compareTo(price), "KORUUSDT 价格绝不能是错误的 10.00");
        // 且当前实际价格在 4 ~ 7 之间
        Assertions.assertTrue(price.compareTo(new BigDecimal("3.00")) > 0 && price.compareTo(new BigDecimal("8.00")) < 0,
                "KORUUSDT 价格应该在合理市场区间 (当前市场价约 5.2x)，实际为: " + price);
    }

    @Test
    @DisplayName("测试当网络不可用时，系统自动使用历史持仓开仓价作为保底，不脱离市场")
    public void testFallbackToPositionPrice() {
        TradingPosition mockPosition = new TradingPosition();
        mockPosition.setSymbol("UNKNOWNCOINUSDT");
        mockPosition.setEntryPrice(new BigDecimal("5.3100"));
        mockPosition.setMarkPrice(new BigDecimal("5.3100"));

        Mockito.when(tradingPositionMapper.selectOne(Mockito.any(LambdaQueryWrapper.class)))
                .thenReturn(mockPosition);

        BigDecimal price = marketDataService.getCurrentPrice("UNKNOWNCOINUSDT");
        Assertions.assertEquals(0, new BigDecimal("5.3100").compareTo(price), "应该回退到持仓开仓价 5.3100");
    }
}
