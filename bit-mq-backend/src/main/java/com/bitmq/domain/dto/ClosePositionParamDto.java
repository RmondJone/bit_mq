package com.bitmq.domain.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
@Schema(description = "手动平仓入参 DTO")
public class ClosePositionParamDto {

    @NotBlank(message = "币种代码不能为空")
    @Schema(description = "待平仓币种代码，例如 BTCUSDT", example = "BTCUSDT")
    private String symbol;
}
