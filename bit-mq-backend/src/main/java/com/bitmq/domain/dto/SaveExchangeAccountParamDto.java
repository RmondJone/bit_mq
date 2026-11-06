package com.bitmq.domain.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
@Schema(description = "交易所账户配置入参 DTO")
public class SaveExchangeAccountParamDto {

    @NotBlank(message = "交易所类型不能为空")
    @Schema(description = "交易所类型: BINANCE, OKX, BYBIT", example = "BINANCE")
    private String exchangeType;

    @Schema(description = "账户别名", example = "我的实盘主账户")
    private String accountName;

    @Schema(description = "API Key")
    private String apiKey;

    @Schema(description = "Secret Key")
    private String secretKey;

    @Schema(description = "Passphrase (OKX专用)")
    private String passphrase;

    @Schema(description = "是否测试网: 0-主网, 1-测试网", example = "0")
    private Integer isTestnet;
}
