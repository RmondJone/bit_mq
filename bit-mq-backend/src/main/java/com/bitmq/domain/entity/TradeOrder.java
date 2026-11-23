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
@TableName("t_trade_order")
@Schema(description = "历史交易订单实体")
public class TradeOrder implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    @Schema(description = "主键ID")
    private Long id;

    @Schema(description = "交易所类型")
    private String exchangeType;

    @Schema(description = "交易对")
    private String symbol;

    @Schema(description = "交易所订单ID")
    private String orderId;

    @Schema(description = "自定义客户端订单ID")
    private String clientOrderId;

    @Schema(description = "买卖方向: BUY, SELL")
    private String side;

    @Schema(description = "持仓方向: LONG, SHORT")
    private String positionSide;

    @Schema(description = "动作: OPEN, CLOSE")
    private String action;

    @Schema(description = "订单类型: MARKET, LIMIT, STOP_MARKET")
    private String orderType;

    @Schema(description = "成交价格")
    private BigDecimal price;

    @Schema(description = "成交数量")
    private BigDecimal quantity;

    @Schema(description = "手续费 USDT")
    private BigDecimal fee;

    @Schema(description = "累计结算资金费用 USDT")
    private BigDecimal fundingFee;

    @Schema(description = "平仓实现盈亏 USDT")
    private BigDecimal realizedPnl;

    @Schema(description = "平仓实现收益率")
    private BigDecimal realizedPnlPct;

    @Schema(description = "平仓净实现盈亏 USDT (扣除手续费与资金费)")
    private BigDecimal netRealizedPnl;

    @Schema(description = "平仓净实现收益率")
    private BigDecimal netRealizedPnlPct;

    @Schema(description = "触发平仓原因")
    private String triggerReason;

    @Schema(description = "订单状态: FILLED, CANCELLED")
    private String status;

    @Schema(description = "是否模拟盘: 1-模拟, 0-实盘")
    private Integer isPaper;

    @Schema(description = "订单创建时间")
    private LocalDateTime createTime;
}
