package com.bitmq.domain.dto;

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
@Schema(description = "系统动态配置列表响应 DTO")
public class SystemConfigListResponseDto {

    @Schema(description = "配置项列表")
    private List<SystemConfigItemDto> list;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Schema(description = "系统配置项条目 DTO")
    public static class SystemConfigItemDto {
        @Schema(description = "配置分组")
        private String configGroup;

        @Schema(description = "配置键")
        private String configKey;

        @Schema(description = "脱敏配置值")
        private String configValue;

        @Schema(description = "是否加密")
        private Integer isEncrypted;

        @Schema(description = "配置描述")
        private String description;
    }
}
