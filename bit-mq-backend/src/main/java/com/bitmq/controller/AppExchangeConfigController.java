package com.bitmq.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.bitmq.common.exception.BusinessException;
import com.bitmq.common.response.Result;
import com.bitmq.config.security.AesCryptoUtil;
import com.bitmq.domain.dto.CheckExchangeConfigParamDto;
import com.bitmq.domain.dto.ExchangeAccountInfoDto;
import com.bitmq.domain.dto.ExchangeAccountResponseDto;
import com.bitmq.domain.dto.ExchangeCheckResultResponseDto;
import com.bitmq.domain.dto.ResetPaperParamDto;
import com.bitmq.domain.dto.SaveExchangeAccountParamDto;
import com.bitmq.domain.dto.SelectExchangeParamDto;
import com.bitmq.domain.entity.ExchangeAccount;
import com.bitmq.domain.entity.StrategyConfig;
import com.bitmq.exchange.factory.ExchangeGatewayFactory;
import com.bitmq.exchange.gateway.PaperTradingGateway;
import com.bitmq.exchange.service.ExchangeHealthCheckService;
import com.bitmq.mapper.ExchangeAccountMapper;
import com.bitmq.mapper.StrategyConfigMapper;
import com.bitmq.strategy.engine.QuantStrategyEngine;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

@Tag(name = "交易所账户凭证管理接口")
@RestController
@RequestMapping("/api/exchange")
@RequiredArgsConstructor
public class AppExchangeConfigController {

    private final ExchangeAccountMapper exchangeAccountMapper;
    private final StrategyConfigMapper strategyConfigMapper;
    private final AesCryptoUtil aesCryptoUtil;
    private final PaperTradingGateway paperTradingGateway;
    private final ExchangeGatewayFactory gatewayFactory;
    private final ExchangeHealthCheckService exchangeHealthCheckService;
    private final QuantStrategyEngine strategyEngine;

    @Operation(summary = "获取各交易所凭证配置列表(脱敏)")
    @GetMapping("/list")
    public Result<List<ExchangeAccountResponseDto>> listExchanges() {
        List<ExchangeAccount> list = exchangeAccountMapper.selectList(new LambdaQueryWrapper<>());
        String activeExchange = gatewayFactory.getActiveLiveExchangeType();
        List<ExchangeAccountResponseDto> dtos = new ArrayList<>();

        for (ExchangeAccount acc : list) {
            boolean hasKey = acc.getApiKey() != null && !acc.getApiKey().trim().isEmpty();
            boolean hasSecret = acc.getSecretKey() != null && !acc.getSecretKey().trim().isEmpty();
            boolean hasPass = acc.getPassphrase() != null && !acc.getPassphrase().trim().isEmpty();

            String maskedKey = maskCredential(hasKey ? aesCryptoUtil.decrypt(acc.getApiKey()) : "");
            String maskedSecret = maskCredential(hasSecret ? aesCryptoUtil.decrypt(acc.getSecretKey()) : "");
            boolean isActive = activeExchange != null && activeExchange.equalsIgnoreCase(acc.getExchangeType());

            dtos.add(ExchangeAccountResponseDto.builder()
                    .exchangeType(acc.getExchangeType())
                    .accountName(acc.getAccountName())
                    .hasApiKey(hasKey)
                    .maskedApiKey(maskedKey)
                    .hasSecretKey(hasSecret)
                    .maskedSecretKey(maskedSecret)
                    .hasPassphrase(hasPass)
                    .isTestnet(acc.getIsTestnet() != null ? acc.getIsTestnet() : 0)
                    .isPaperTrading(acc.getIsPaperTrading())
                    .balanceUsdt(acc.getBalanceUsdt())
                    .availableBalanceUsdt(acc.getAvailableBalanceUsdt())
                    .status(acc.getStatus())
                    .isActive(isActive)
                    .build());
        }

        return Result.success(dtos);
    }

    @Operation(summary = "保存或更新交易所 API Key (支持同时配置3家主流交易所，AES加密存储)")
    @PostMapping("/saveConfig")
    public Result<Void> saveExchangeConfig(@Valid @RequestBody SaveExchangeAccountParamDto param) {
        String type = param.getExchangeType().trim().toUpperCase();
        if (!isSupportedLiveExchange(type)) {
            throw new BusinessException("不支持的交易所类型: " + type + "，仅支持 BINANCE、OKX、BYBIT");
        }

        ExchangeAccount existing = exchangeAccountMapper.selectOne(
                new LambdaQueryWrapper<ExchangeAccount>().eq(ExchangeAccount::getExchangeType, type)
        );

        boolean isNew = (existing == null);
        if (isNew) {
            existing = new ExchangeAccount();
            existing.setExchangeType(type);
            existing.setIsPaperTrading(0);
            existing.setBalanceUsdt(BigDecimal.ZERO);
            existing.setAvailableBalanceUsdt(BigDecimal.ZERO);
            existing.setIsTestnet(0);
        }

        if (param.getAccountName() != null && !param.getAccountName().trim().isEmpty()) {
            existing.setAccountName(param.getAccountName().trim());
        } else if (isNew || existing.getAccountName() == null || existing.getAccountName().trim().isEmpty()) {
            existing.setAccountName(type + " 实盘账户");
        }

        if (isRealInput(param.getApiKey())) {
            existing.setApiKey(aesCryptoUtil.encrypt(param.getApiKey().trim()));
        }
        if (isRealInput(param.getSecretKey())) {
            existing.setSecretKey(aesCryptoUtil.encrypt(param.getSecretKey().trim()));
        }
        if (isRealInput(param.getPassphrase())) {
            existing.setPassphrase(aesCryptoUtil.encrypt(param.getPassphrase().trim()));
        }
        if (param.getIsTestnet() != null) {
            existing.setIsTestnet(param.getIsTestnet());
        }

        if (existing.getApiKey() == null || existing.getApiKey().trim().isEmpty()
                || existing.getSecretKey() == null || existing.getSecretKey().trim().isEmpty()) {
            throw new BusinessException("首次配置 " + type + " 时，API Key 和 Secret Key 不能为空");
        }
        if ("OKX".equals(type) && (existing.getPassphrase() == null || existing.getPassphrase().trim().isEmpty())) {
            throw new BusinessException("OKX 必须配置 Passphrase 口令密码");
        }

        StrategyConfig strategyConfig = strategyEngine.getOrCreateConfig();
        String currentActive = strategyConfig.getActiveExchange();
        boolean hasValidActive = currentActive != null && !currentActive.trim().isEmpty()
                && hasConfiguredKey(currentActive.trim().toUpperCase());

        // 若系统尚无任何已激活实盘交易所，自动激活当前配置；否则保留原接入选择，仅保存凭证
        if (!hasValidActive || type.equalsIgnoreCase(currentActive)) {
            existing.setStatus("ACTIVE");
            strategyConfigMapper.update(null, new LambdaUpdateWrapper<StrategyConfig>()
                    .eq(StrategyConfig::getId, strategyConfig.getId())
                    .set(StrategyConfig::getActiveExchange, type));
        } else {
            existing.setStatus("INACTIVE");
        }

        if (existing.getId() == null) {
            exchangeAccountMapper.insert(existing);
        } else {
            exchangeAccountMapper.updateById(existing);
        }

        return Result.success();
    }

    @Operation(summary = "切换当前唯一激活接入的实盘交易所 (最多选择1家)")
    @PostMapping("/select")
    public Result<Void> selectActiveExchange(@Valid @RequestBody SelectExchangeParamDto param) {
        String type = param.getExchangeType().trim().toUpperCase();
        if (!isSupportedLiveExchange(type)) {
            throw new BusinessException("不支持的交易所类型: " + type + "，仅支持 BINANCE、OKX、BYBIT");
        }
        if (!hasConfiguredKey(type)) {
            throw new BusinessException("请先在下方配置并保存 " + type + " 的 API 凭证后再启用接入");
        }

        StrategyConfig config = strategyEngine.getOrCreateConfig();
        strategyConfigMapper.update(null, new LambdaUpdateWrapper<StrategyConfig>()
                .eq(StrategyConfig::getId, config.getId())
                .set(StrategyConfig::getActiveExchange, type));

        syncActiveExchangeStatuses(type);
        return Result.success();
    }

    @Operation(summary = "测试交易所 API 连通性并实时拉取账户余额与用户信息")
    @PostMapping("/check")
    public Result<ExchangeCheckResultResponseDto> checkExchangeConnection(@Valid @RequestBody CheckExchangeConfigParamDto param) {
        ExchangeCheckResultResponseDto result = exchangeHealthCheckService.checkExchangeHealth(param);
        return Result.success(result);
    }

    @Operation(summary = "实时查询交易所账户余额与用户信息")
    @PostMapping("/account-info")
    public Result<ExchangeAccountInfoDto> queryAccountInfo(@Valid @RequestBody CheckExchangeConfigParamDto param) {
        ExchangeAccountInfoDto info = exchangeHealthCheckService.queryExchangeAccountInfo(param);
        return Result.success(info);
    }

    @Operation(summary = "一键重置模拟仓资金")
    @PostMapping("/resetPaper")
    public Result<Void> resetPaperTrading(@RequestBody ResetPaperParamDto param) {
        paperTradingGateway.resetBalance(param.getAmount());
        return Result.success();
    }

    private void syncActiveExchangeStatuses(String activeType) {
        List<ExchangeAccount> liveAccounts = exchangeAccountMapper.selectList(
                new LambdaQueryWrapper<ExchangeAccount>().ne(ExchangeAccount::getExchangeType, "PAPER")
        );
        for (ExchangeAccount acc : liveAccounts) {
            String targetStatus = activeType.equalsIgnoreCase(acc.getExchangeType()) ? "ACTIVE" : "INACTIVE";
            if (!targetStatus.equalsIgnoreCase(acc.getStatus())) {
                acc.setStatus(targetStatus);
                exchangeAccountMapper.updateById(acc);
            }
        }
    }

    private boolean hasConfiguredKey(String exchangeType) {
        ExchangeAccount acc = exchangeAccountMapper.selectOne(
                new LambdaQueryWrapper<ExchangeAccount>().eq(ExchangeAccount::getExchangeType, exchangeType)
        );
        return acc != null
                && acc.getApiKey() != null && !acc.getApiKey().trim().isEmpty()
                && acc.getSecretKey() != null && !acc.getSecretKey().trim().isEmpty();
    }

    private boolean isSupportedLiveExchange(String type) {
        return "BINANCE".equals(type) || "OKX".equals(type) || "BYBIT".equals(type);
    }

    private boolean isRealInput(String val) {
        return val != null && !val.trim().isEmpty() && !val.contains("***");
    }

    private String maskCredential(String plain) {
        if (plain == null || plain.trim().isEmpty()) {
            return "";
        }
        String trimmed = plain.trim();
        if (trimmed.length() > 6) {
            return trimmed.substring(0, 3) + "******" + trimmed.substring(trimmed.length() - 3);
        }
        return "******";
    }
}
