package com.bitmq.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bitmq.common.response.Result;
import com.bitmq.config.security.AesCryptoUtil;
import com.bitmq.domain.dto.ExchangeAccountResponseDto;
import com.bitmq.domain.dto.ResetPaperParamDto;
import com.bitmq.domain.dto.SaveExchangeAccountParamDto;
import com.bitmq.domain.entity.ExchangeAccount;
import com.bitmq.exchange.gateway.PaperTradingGateway;
import com.bitmq.mapper.ExchangeAccountMapper;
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

@Tag(name = "交易所账户凭证管理接口")
@RestController
@RequestMapping("/api/exchange")
@RequiredArgsConstructor
public class AppExchangeConfigController {

    private final ExchangeAccountMapper exchangeAccountMapper;
    private final AesCryptoUtil aesCryptoUtil;
    private final PaperTradingGateway paperTradingGateway;

    @Operation(summary = "获取各交易所凭证配置列表(脱敏)")
    @GetMapping("/list")
    public Result<List<ExchangeAccountResponseDto>> listExchanges() {
        List<ExchangeAccount> list = exchangeAccountMapper.selectList(new LambdaQueryWrapper<>());
        List<ExchangeAccountResponseDto> dtos = new ArrayList<>();

        for (ExchangeAccount acc : list) {
            String maskedKey = "";
            boolean hasKey = acc.getApiKey() != null && !acc.getApiKey().trim().isEmpty();
            if (hasKey) {
                String plain = aesCryptoUtil.decrypt(acc.getApiKey());
                if (plain.length() > 6) {
                    maskedKey = plain.substring(0, 3) + "******" + plain.substring(plain.length() - 3);
                } else {
                    maskedKey = "******";
                }
            }

            dtos.add(ExchangeAccountResponseDto.builder()
                    .exchangeType(acc.getExchangeType())
                    .accountName(acc.getAccountName())
                    .hasApiKey(hasKey)
                    .maskedApiKey(maskedKey)
                    .isTestnet(acc.getIsTestnet())
                    .isPaperTrading(acc.getIsPaperTrading())
                    .balanceUsdt(acc.getBalanceUsdt())
                    .status(acc.getStatus())
                    .build());
        }

        return Result.success(dtos);
    }

    @Operation(summary = "保存或更新交易所 API Key (AES加密存储)")
    @PostMapping("/saveConfig")
    public Result<Void> saveExchangeConfig(@Valid @RequestBody SaveExchangeAccountParamDto param) {
        String type = param.getExchangeType().toUpperCase();
        ExchangeAccount existing = exchangeAccountMapper.selectOne(
                new LambdaQueryWrapper<ExchangeAccount>().eq(ExchangeAccount::getExchangeType, type)
        );

        if (existing == null) {
            existing = new ExchangeAccount();
            existing.setExchangeType(type);
            existing.setAccountName(param.getAccountName() != null ? param.getAccountName() : type + "账户");
            existing.setIsPaperTrading(0);
        }

        if (param.getApiKey() != null && !param.getApiKey().trim().isEmpty()) {
            existing.setApiKey(aesCryptoUtil.encrypt(param.getApiKey().trim()));
        }
        if (param.getSecretKey() != null && !param.getSecretKey().trim().isEmpty()) {
            existing.setSecretKey(aesCryptoUtil.encrypt(param.getSecretKey().trim()));
        }
        if (param.getPassphrase() != null && !param.getPassphrase().trim().isEmpty()) {
            existing.setPassphrase(aesCryptoUtil.encrypt(param.getPassphrase().trim()));
        }
        if (param.getIsTestnet() != null) {
            existing.setIsTestnet(param.getIsTestnet());
        }

        if (existing.getId() == null) {
            exchangeAccountMapper.insert(existing);
        } else {
            exchangeAccountMapper.updateById(existing);
        }

        return Result.success();
    }

    @Operation(summary = "一键重置模拟仓资金")
    @PostMapping("/resetPaper")
    public Result<Void> resetPaperTrading(@RequestBody ResetPaperParamDto param) {
        paperTradingGateway.resetBalance(param.getAmount());
        return Result.success();
    }
}
