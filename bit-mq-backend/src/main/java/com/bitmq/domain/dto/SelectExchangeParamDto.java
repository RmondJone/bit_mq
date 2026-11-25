package com.bitmq.domain.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "切换当前唯一激活接入的实盘交易所入参")
public class SelectExchangeParamDto {

    @NotBlank(message = "交易所类型不能为空")
    @Schema(description = "目标接入的交易所类型: BINANCE, OKX, BYBIT", example = "BINANCE")
    private String exchangeType;
}
