package com.bitmq.domain.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "交易所连通性测试与账户状态检测结果响应 DTO")
public class ExchangeCheckResultResponseDto {

    @Schema(description = "交易所 API 是否连通且鉴权通过", example = "true")
    private Boolean available;

    @Schema(description = "交易所类型: BINANCE, OKX, BYBIT", example = "BINANCE")
    private String exchangeType;

    @Schema(description = "运行环境: MAINNET, TESTNET", example = "MAINNET")
    private String environment;

    @Schema(description = "实际探测的交易所 API 端点", example = "https://fapi.binance.com")
    private String endpointUrl;

    @Schema(description = "API 往返响应耗时 (毫秒)", example = "215")
    private Long responseTimeMs;

    @Schema(description = "连通性检测详细状态说明或报错原因", example = "Binance 合约 API 连通正常，已完成实时余额与用户信息同步！")
    private String message;

    @Schema(description = "实时拉取的账户余额与用户信息详情")
    private ExchangeAccountInfoDto accountInfo;
}
