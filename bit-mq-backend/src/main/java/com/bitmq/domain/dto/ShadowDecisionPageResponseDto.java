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
@Schema(description = "LLM 影子决策分页查询结果实体 DTO")
public class ShadowDecisionPageResponseDto implements Serializable {

    private static final long serialVersionUID = 1L;

    @Schema(description = "影子决策列表 (轻量列，不含 prompt/raw/context)")
    private List<LlmShadowDecision> list;

    @Schema(description = "总条数")
    private long total;

    @Schema(description = "当前页码")
    private int pageNo;

    @Schema(description = "每页大小")
    private int pageSize;
}
