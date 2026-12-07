package com.bitmq.domain.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.math.BigDecimal;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "影子决策门禁明细")
public class ShadowGateDetailDto implements Serializable {

    private static final long serialVersionUID = 1L;

    @Schema(description = "止损价距 (价格比例)")
    private BigDecimal stopPricePct;

    @Schema(description = "旧空间门槛 0.5%")
    private BigDecimal oldRequiredSpacePct;

    @Schema(description = "新动态空间门槛")
    private BigDecimal newRequiredSpacePct;

    @Schema(description = "距最近[强]阻击位距离, -1=无")
    private BigDecimal nearestStrongDistPct;

    @Schema(description = "旧 0.5% 门槛是否放行")
    private boolean oldSpacePass;

    @Schema(description = "新动态门槛是否放行")
    private boolean newSpacePass;

    @Schema(description = "置信度门禁是否通过")
    private boolean confidencePass;

    @Schema(description = "体制门禁是否通过")
    private boolean regimePass;
}
