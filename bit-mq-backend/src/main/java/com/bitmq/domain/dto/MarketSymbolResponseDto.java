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
@Schema(description = "市场可交易合约交易对响应 DTO")
public class MarketSymbolResponseDto {

    @Schema(description = "交易对代码，例如 NVDAUSDT, BTCUSDT", example = "NVDAUSDT")
    private String symbol;

    @Schema(description = "标的资产代码，例如 NVDA, BTC", example = "NVDA")
    private String baseAsset;

    @Schema(description = "结算币种，例如 USDT", example = "USDT")
    private String settleCcy;

    @Schema(description = "显示全称，例如 NVIDIA Corp, Bitcoin", example = "NVIDIA Corp")
    private String displayName;

    @Schema(description = "资产分类，例如 股票代币/合成资产, 主流加密货币, DeFi, Layer1, Meme", example = "股票代币/合成资产")
    private String category;

    @Schema(description = "最大支持杠杆倍数", example = "50")
    private Integer maxLeverage;
}
