package com.bitmq.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("t_exchange_account")
@Schema(description = "交易所账户凭证与资产实体")
public class ExchangeAccount implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    @Schema(description = "主键ID")
    private Long id;

    @Schema(description = "交易所类型: BINANCE, OKX, BYBIT, PAPER")
    private String exchangeType;

    @Schema(description = "账户名称别名")
    private String accountName;

    @Schema(description = "API Key (密文)")
    private String apiKey;

    @Schema(description = "Secret Key (密文)")
    private String secretKey;

    @Schema(description = "Passphrase (密文, OKX专用)")
    private String passphrase;

    @Schema(description = "是否测试网: 0-否, 1-是")
    private Integer isTestnet;

    @Schema(description = "是否模拟仓: 0-实盘, 1-模拟盘")
    private Integer isPaperTrading;

    @Schema(description = "总权益 USDT")
    private BigDecimal balanceUsdt;

    @Schema(description = "可用保证金余额 USDT")
    private BigDecimal availableBalanceUsdt;

    @Schema(description = "状态: ACTIVE, INACTIVE, ERROR")
    private String status;

    @Schema(description = "创建时间")
    private LocalDateTime createTime;

    @Schema(description = "更新时间")
    private LocalDateTime updateTime;
}
