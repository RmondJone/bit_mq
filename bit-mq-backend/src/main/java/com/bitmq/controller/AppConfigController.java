package com.bitmq.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bitmq.brain.service.LlmHealthCheckService;
import com.bitmq.common.response.Result;
import com.bitmq.config.dynamic.DynamicConfigService;
import com.bitmq.domain.dto.CheckLlmConfigParamDto;
import com.bitmq.domain.dto.CodePlanQuotaInfoDto;
import com.bitmq.domain.dto.LlmCheckResultResponseDto;
import com.bitmq.domain.dto.SaveSystemConfigParamDto;
import com.bitmq.domain.dto.SystemConfigListResponseDto;
import com.bitmq.domain.entity.SystemConfig;
import com.bitmq.mapper.SystemConfigMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Tag(name = "系统动态配置中心接口")
@RestController
@RequestMapping("/api/config")
@RequiredArgsConstructor
public class AppConfigController {

    private final DynamicConfigService configService;
    private final SystemConfigMapper systemConfigMapper;
    private final LlmHealthCheckService llmHealthCheckService;

    @Operation(summary = "查询所有运行时配置(敏感信息已脱敏)")
    @GetMapping("/list")
    public Result<SystemConfigListResponseDto> listConfigs() {
        List<SystemConfig> list = systemConfigMapper.selectList(new LambdaQueryWrapper<>());
        Map<String, String> maskedMap = configService.getAllConfigMasked();

        List<SystemConfigListResponseDto.SystemConfigItemDto> dtos = new ArrayList<>();
        for (SystemConfig cfg : list) {
            String maskedVal = maskedMap.getOrDefault(cfg.getConfigKey(), "******");
            dtos.add(SystemConfigListResponseDto.SystemConfigItemDto.builder()
                    .configGroup(cfg.getConfigGroup())
                    .configKey(cfg.getConfigKey())
                    .configValue(maskedVal)
                    .isEncrypted(cfg.getIsEncrypted())
                    .description(cfg.getDescription())
                    .build());
        }

        return Result.success(SystemConfigListResponseDto.builder().list(dtos).build());
    }

    @Operation(summary = "保存或热更新系统配置项 (大模型Key/URL等)")
    @PostMapping("/save")
    public Result<Void> saveConfig(@Valid @RequestBody SaveSystemConfigParamDto param) {
        boolean encrypt = param.getIsEncrypted() != null && param.getIsEncrypted() == 1;
        configService.updateConfig(
                param.getConfigGroup(),
                param.getConfigKey(),
                param.getConfigValue(),
                encrypt,
                param.getDescription()
        );
        return Result.success();
    }

    @Operation(summary = "检测大模型是否可用及查询Code Plan额度")
    @PostMapping("/check-llm")
    public Result<LlmCheckResultResponseDto> checkLlm(@Valid @RequestBody CheckLlmConfigParamDto param) {
        LlmCheckResultResponseDto result = llmHealthCheckService.checkLlmHealth(param);
        return Result.success(result);
    }

    @Operation(summary = "单独查询大模型额度与配额使用情况 (Code Plan 或账户余额)")
    @PostMapping("/check-quota")
    public Result<CodePlanQuotaInfoDto> checkQuota(@Valid @RequestBody CheckLlmConfigParamDto param) {
        CodePlanQuotaInfoDto quota = llmHealthCheckService.checkLlmQuota(param);
        return Result.success(quota);
    }
}
