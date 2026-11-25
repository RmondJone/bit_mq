package com.bitmq.domain.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "交易所账户脱敏回显 DTO")
public class ExchangeAccountResponseDto {

    @Schema(description = "交易所类型: BINANCE, OKX, BYBIT, PAPER")
    private String exchangeType;

    @Schema(description = "账户别名")
    private String accountName;

    @Schema(description = "是否已配置 API Key")
    private boolean hasApiKey;

    @Schema(description = "脱敏后的 API Key (如 abc***xyz)")
    private String maskedApiKey;

    @Schema(description = "是否已配置 Secret Key")
    private boolean hasSecretKey;

    @Schema(description = "脱敏后的 Secret Key (如 ***xyz)")
    private String maskedSecretKey;

    @Schema(description = "是否已配置 Passphrase (OKX专用)")
    private boolean hasPassphrase;

    @Schema(description = "是否测试网: 0-否, 1-是")
    private Integer isTestnet;

    @Schema(description = "是否模拟盘: 1-模拟, 0-实盘")
    private Integer isPaperTrading;

    @Schema(description = "账户权益 USDT")
    private BigDecimal balanceUsdt;

    @Schema(description = "可用余额 USDT")
    private BigDecimal availableBalanceUsdt;

    @Schema(description = "状态: ACTIVE, INACTIVE")
    private String status;

    @Schema(description = "是否为当前唯一激活接入的实盘交易所")
    private boolean isActive;
}
