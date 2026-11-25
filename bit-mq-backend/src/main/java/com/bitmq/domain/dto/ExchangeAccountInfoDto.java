package com.bitmq.domain.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "交易所实时账户余额与用户信息详情 DTO")
public class ExchangeAccountInfoDto {

    @Schema(description = "是否成功获取到实时账户数据", example = "true")
    private Boolean querySuccess;

    @Schema(description = "交易所类型: BINANCE, OKX, BYBIT", example = "BINANCE")
    private String exchangeType;

    @Schema(description = "运行环境: MAINNET(主网实盘), TESTNET(官方测试网/模拟盘)", example = "MAINNET")
    private String environment;

    @Schema(description = "用户 UID 或账户标识", example = "123456789")
    private String uid;

    @Schema(description = "API 备注或账户别名", example = "我的实盘主账户")
    private String accountLabel;

    @Schema(description = "VIP / 手续费等级", example = "FeeTier 0")
    private String vipLevel;

    @Schema(description = "账户/保证金模式", example = "统一交易账户 (UTA)")
    private String accountMode;

    @Schema(description = "持仓模式", example = "单向持仓 (One-Way)")
    private String positionMode;

    @Schema(description = "是否具备合约交易权限", example = "true")
    private Boolean canTrade;

    @Schema(description = "API 权限明细描述", example = "合约交易, 只读")
    private String permissions;

    @Schema(description = "绑定 IP 白名单信息", example = "未限制 / 未返回")
    private String ipBound;

    @Schema(description = "账户总权益 (USDT)", example = "10250.50")
    private BigDecimal totalEquityUsdt;

    @Schema(description = "可用保证金余额 (USDT)", example = "9800.20")
    private BigDecimal availableBalanceUsdt;

    @Schema(description = "钱包静态余额 (USDT)", example = "10200.00")
    private BigDecimal walletBalanceUsdt;

    @Schema(description = "当前未实现盈亏 (USDT)", example = "50.50")
    private BigDecimal unrealizedPnlUsdt;

    @Schema(description = "当前交易所活动合约持仓数", example = "1")
    private Integer openPositionsCount;

    @Schema(description = "主要币种资产分布摘要", example = "USDT: 10200.00 | BNB: 0.52")
    private String assetSummary;

    @Schema(description = "查询状态说明或提示", example = "已实时同步交易所账户资产与用户信息")
    private String message;
}
