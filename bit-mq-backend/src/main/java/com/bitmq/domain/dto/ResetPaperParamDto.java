package com.bitmq.domain.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;

@Data
@Schema(description = "重置模拟仓入参 DTO")
public class ResetPaperParamDto {

    @Schema(description = "重置金额 USDT", example = "10000.00")
    private BigDecimal amount = new BigDecimal("10000.00");
}
