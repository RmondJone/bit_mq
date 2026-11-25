package com.bitmq.strategy.service;

import com.bitmq.domain.dto.LivePositionResponseDto;
import com.bitmq.domain.entity.StrategyConfig;
import com.bitmq.domain.entity.TradingPosition;
import com.bitmq.exchange.gateway.ExchangeGateway;
import com.bitmq.exchange.model.ExchangePositionInfo;
import com.bitmq.mapper.TradingPositionMapper;
import com.bitmq.market.client.MarketWebSocketClient;
import com.bitmq.market.service.MarketDataService;
import com.bitmq.strategy.calculator.PositionPnLCalculator;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class LivePositionSyncServiceTest {

    private TradingPositionMapper tradingPositionMapper;
    private PositionPnLCalculator pnlCalculator;
    private MarketDataService marketDataService;
    private MarketWebSocketClient marketWebSocketClient;
    private LivePositionSyncService syncService;

    @BeforeEach
    public void setup() {
        tradingPositionMapper = Mockito.mock(TradingPositionMapper.class);
        pnlCalculator = new PositionPnLCalculator();
        marketDataService = Mockito.mock(MarketDataService.class);
        marketWebSocketClient = Mockito.mock(MarketWebSocketClient.class);
        syncService = new LivePositionSyncService(
                tradingPositionMapper,
                pnlCalculator,
                marketDataService,
                marketWebSocketClient
        );
    }

    @Test
    @DisplayName("交易所手工平仓后，展示层 buildLivePositionDtos 也能同步将本地仓位标为 CLOSED 并停止返回")
    public void testExternalCloseSyncsEvenWhenBuildingDtos() {
        ExchangeGateway gateway = Mockito.mock(ExchangeGateway.class);
        when(gateway.getExchangeType()).thenReturn("OKX");
        when(gateway.fetchAllPositionsSafely()).thenReturn(Optional.of(Collections.emptyList()));

        TradingPosition pos = buildOpenLivePosition(101L, "OKX", "BTCUSDT", "LONG", LocalDateTime.now().minusSeconds(10));
        StrategyConfig config = new StrategyConfig();
        config.setIsPaperMode(0);
        config.setMarginMode("ISOLATED");

        // 第一次快照：记录第 1 次 miss，尚不关闭（防止瞬时抖动）
        List<LivePositionResponseDto> firstDtos = syncService.buildLivePositionDtos(
                List.of(pos), config, gateway, false
        );
        Assertions.assertEquals(1, firstDtos.size());
        Assertions.assertEquals("OPEN", pos.getStatus());

        // 同一个 1.2s 缓存周期内再次调用：不会重复累加 miss 次数
        List<LivePositionResponseDto> cachedDtos = syncService.buildLivePositionDtos(
                List.of(pos), config, gateway, false
        );
        Assertions.assertEquals(1, cachedDtos.size());
        Assertions.assertEquals("OPEN", pos.getStatus());
        verify(gateway, times(1)).fetchAllPositionsSafely();

        // 模拟缓存过期后的第 2 次全新拉取：连续 2 次确认无持仓，自动 CLOSED 并从返回列表移除
        syncService.invalidateCache("OKX");
        List<LivePositionResponseDto> secondDtos = syncService.buildLivePositionDtos(
                List.of(pos), config, gateway, false
        );
        Assertions.assertTrue(secondDtos.isEmpty());
        Assertions.assertEquals("CLOSED", pos.getStatus());
        Assertions.assertNotNull(pos.getCloseTime());
        verify(tradingPositionMapper, times(1)).updateById(pos);
    }

    @Test
    @DisplayName("交易所接口失败或限流时进入冷却退避，不穿透重试也不误平仓")
    public void testFailureCooldownPreventsRetryStormAndFalseClose() {
        ExchangeGateway gateway = Mockito.mock(ExchangeGateway.class);
        when(gateway.getExchangeType()).thenReturn("BINANCE");
        when(gateway.fetchAllPositionsSafely()).thenReturn(Optional.empty());

        TradingPosition pos = buildOpenLivePosition(102L, "BINANCE", "ETHUSDT", "SHORT", LocalDateTime.now().minusMinutes(5));
        StrategyConfig config = new StrategyConfig();
        config.setIsPaperMode(0);

        for (int i = 0; i < 5; i++) {
            List<LivePositionResponseDto> dtos = syncService.buildLivePositionDtos(
                    List.of(pos), config, gateway, false
            );
            Assertions.assertEquals(1, dtos.size());
            Assertions.assertEquals("OPEN", pos.getStatus());
        }

        // 冷却期内只真实调用过 1 次交易所接口
        verify(gateway, times(1)).fetchAllPositionsSafely();
        verify(tradingPositionMapper, times(0)).updateById(any());
    }

    @Test
    @DisplayName("并发读取触发缓存过期时只向交易所发起一次请求（单飞锁）")
    public void testConcurrentCacheMissOnlyFetchesOnce() throws Exception {
        ExchangeGateway gateway = Mockito.mock(ExchangeGateway.class);
        when(gateway.getExchangeType()).thenReturn("BYBIT");
        AtomicInteger calls = new AtomicInteger(0);
        when(gateway.fetchAllPositionsSafely()).thenAnswer(inv -> {
            calls.incrementAndGet();
            Thread.sleep(60L);
            return Optional.of(List.of(ExchangePositionInfo.builder()
                    .exchangeType("BYBIT")
                    .symbol("SOLUSDT")
                    .side("LONG")
                    .entryPrice(new BigDecimal("150"))
                    .markPrice(new BigDecimal("152"))
                    .quantity(new BigDecimal("2"))
                    .marginAmount(new BigDecimal("60"))
                    .leverage(5)
                    .liquidationPrice(new BigDecimal("120"))
                    .unrealizedPnl(new BigDecimal("4"))
                    .unrealizedPnlPct(new BigDecimal("0.0667"))
                    .build()));
        });

        TradingPosition pos = buildOpenLivePosition(103L, "BYBIT", "SOLUSDT", "LONG", LocalDateTime.now().minusMinutes(1));
        int threads = 6;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);

        for (int i = 0; i < threads; i++) {
            pool.submit(() -> {
                ready.countDown();
                try {
                    go.await();
                    syncService.syncPositions(gateway, List.of(pos), false);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            });
        }
        ready.await();
        go.countDown();
        done.await();
        pool.shutdown();

        Assertions.assertEquals(1, calls.get());
    }

    @Test
    @DisplayName("不同交易所持仓不会被当前网关误判为外部平仓")
    public void testDifferentExchangePositionNotFalselyClosed() {
        ExchangeGateway binanceGateway = Mockito.mock(ExchangeGateway.class);
        when(binanceGateway.getExchangeType()).thenReturn("BINANCE");
        when(binanceGateway.fetchAllPositionsSafely()).thenReturn(Optional.of(Collections.emptyList()));

        TradingPosition okxPos = buildOpenLivePosition(104L, "OKX", "BTCUSDT", "LONG", LocalDateTime.now().minusMinutes(2));

        syncService.syncPositions(binanceGateway, List.of(okxPos), true);
        syncService.invalidateCache("BINANCE");
        syncService.syncPositions(binanceGateway, List.of(okxPos), true);

        Assertions.assertEquals("OPEN", okxPos.getStatus());
        verify(tradingPositionMapper, times(0)).updateById(any());
    }

    private TradingPosition buildOpenLivePosition(Long id, String exchangeType, String symbol, String side, LocalDateTime openTime) {
        TradingPosition pos = new TradingPosition();
        pos.setId(id);
        pos.setExchangeType(exchangeType);
        pos.setSymbol(symbol);
        pos.setSide(side);
        pos.setEntryPrice(new BigDecimal("60000"));
        pos.setMarkPrice(new BigDecimal("60500"));
        pos.setQuantity(new BigDecimal("0.01"));
        pos.setMarginAmount(new BigDecimal("120"));
        pos.setLeverage(5);
        pos.setOpenFee(new BigDecimal("0.3"));
        pos.setAccumulatedFundingFee(BigDecimal.ZERO);
        pos.setStatus("OPEN");
        pos.setOpenTime(openTime);
        return pos;
    }
}
