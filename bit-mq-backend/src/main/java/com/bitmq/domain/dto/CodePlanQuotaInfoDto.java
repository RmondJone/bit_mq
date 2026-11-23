package com.bitmq.domain.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "大模型 Code Plan 套餐额度监控详情响应实体")
public class CodePlanQuotaInfoDto {

    @Schema(description = "Code Plan 套餐档位，如 Lite、Pro、Max 等", example = "Pro")
    private String planLevel;

    @Schema(description = "5小时额度已消耗百分比 (0.0 - 100.0)", example = "15.5")
    private Double fiveHourPercentage;

    @Schema(description = "5小时总额度 Token 限制 (若平台提供)", example = "40000000")
    private Long fiveHourTotal;

    @Schema(description = "5小时已使用额度 Token 估算", example = "6200000")
    private Long fiveHourUsed;

    @Schema(description = "5小时额度下一次重置时间戳 (毫秒)", example = "1774332400000")
    private Long fiveHourNextResetTime;

    @Schema(description = "5小时额度重置倒计时格式化字符串", example = "2h 45m")
    private String fiveHourResetCountdown;

    @Schema(description = "周额度已消耗百分比 (0.0 - 100.0)", example = "35.2")
    private Double weeklyPercentage;

    @Schema(description = "周额度总限额 Token 限制 (若平台提供)", example = "200000000")
    private Long weeklyTotal;

    @Schema(description = "周额度已使用 Token 估算", example = "70400000")
    private Long weeklyUsed;

    @Schema(description = "周额度下一次重置时间戳 (毫秒)", example = "1774889200000")
    private Long weeklyNextResetTime;

    @Schema(description = "周额度重置倒计时格式化字符串", example = "4d 18h")
    private String weeklyResetCountdown;

    @Schema(description = "额度类型，如 CODE_PLAN (套餐模式) 或 BALANCE (账户余额模式) 或 UNSUPPORTED", example = "CODE_PLAN")
    private String quotaType;

    @Schema(description = "账户余额描述信息 (按量付费用户)", example = "28.50 CNY")
    private String balanceInfo;

    @Schema(description = "额度查询是否成功", example = "true")
    private Boolean querySuccess;

    @Schema(description = "额度查询状态或提示描述", example = "MiniMax Token Plan 套餐额度已成功同步")
    private String message;
}
