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
@TableName("t_trading_position")
@Schema(description = "实时活动持仓记录实体")
public class TradingPosition implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    @Schema(description = "主键ID")
    private Long id;

    @Schema(description = "交易所类型")
    private String exchangeType;

    @Schema(description = "交易对代码")
    private String symbol;

    @Schema(description = "持仓方向: LONG, SHORT")
    private String side;

    @Schema(description = "开仓均价")
    private BigDecimal entryPrice;

    @Schema(description = "最新标记价格")
    private BigDecimal markPrice;

    @Schema(description = "持仓数量")
    private BigDecimal quantity;

    @Schema(description = "占用保证金 USDT")
    private BigDecimal marginAmount;

    @Schema(description = "杠杆倍数")
    private Integer leverage;

    @Schema(description = "强平预估价格")
    private BigDecimal liquidationPrice;

    @Schema(description = "未实现盈亏 USDT")
    private BigDecimal unrealizedPnl;

    @Schema(description = "未实现收益率 (如 0.1500 代表 15.0%)")
    private BigDecimal unrealizedPnlPct;

    @Schema(description = "历史最高未实现收益率")
    private BigDecimal peakPnlPct;

    @Schema(description = "当前已锁定的阶梯档位 (如 0.10, 0.20, 0.30)")
    private BigDecimal highestLadderTier;

    @Schema(description = "连续跌破当前档位计数")
    private Integer retraceCount;

    @Schema(description = "状态: OPEN, CLOSING, CLOSED")
    private String status;

    @Schema(description = "开仓时间")
    private LocalDateTime openTime;

    @Schema(description = "平仓时间")
    private LocalDateTime closeTime;

    @Schema(description = "创建时间")
    private LocalDateTime createTime;

    @Schema(description = "更新时间")
    private LocalDateTime updateTime;
}
