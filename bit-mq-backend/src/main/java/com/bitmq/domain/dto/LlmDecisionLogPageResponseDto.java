package com.bitmq.domain.dto;

import com.bitmq.domain.entity.LlmDecisionLog;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "大模型决策历史分页查询结果实体 DTO")
public class LlmDecisionLogPageResponseDto {

    @Schema(description = "决策历史列表")
    private List<LlmDecisionLog> list;

    @Schema(description = "总条数")
    private long total;

    @Schema(description = "当前页码")
    private int pageNo;

    @Schema(description = "每页大小")
    private int pageSize;
}
