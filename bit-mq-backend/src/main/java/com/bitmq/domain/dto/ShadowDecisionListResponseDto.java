package com.bitmq.domain.dto;

import com.bitmq.domain.entity.LlmShadowDecision;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "影子决策列表响应")
public class ShadowDecisionListResponseDto implements Serializable {

    private static final long serialVersionUID = 1L;

    @Schema(description = "影子决策记录列表")
    private List<LlmShadowDecision> list;

    @Schema(description = "总记录数")
    private Long total;
}
