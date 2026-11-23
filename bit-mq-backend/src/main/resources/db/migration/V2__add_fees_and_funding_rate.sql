-- V2: 增加交易手续费与资金费率字段支持净值风控与精确对账

ALTER TABLE `t_trading_position`
    ADD COLUMN `open_fee` DECIMAL(24, 8) NOT NULL DEFAULT 0.00000000 COMMENT '开仓手续费 (USDT)' AFTER `margin_amount`,
    ADD COLUMN `accumulated_funding_fee` DECIMAL(24, 8) NOT NULL DEFAULT 0.00000000 COMMENT '累计资金费用 (USDT)' AFTER `open_fee`,
    ADD COLUMN `last_funding_time` DATETIME COMMENT '最近一次资金费结算时间' AFTER `accumulated_funding_fee`,
    ADD COLUMN `net_unrealized_pnl` DECIMAL(24, 8) NOT NULL DEFAULT 0.00000000 COMMENT '净未实现盈亏 (USDT，扣除双边手续费与资金费)' AFTER `unrealized_pnl`,
    ADD COLUMN `net_unrealized_pnl_pct` DECIMAL(10, 4) NOT NULL DEFAULT 0.0000 COMMENT '净未实现收益率 (扣费净值，用于严格止盈止损)' AFTER `unrealized_pnl_pct`;

ALTER TABLE `t_trade_order`
    ADD COLUMN `funding_fee` DECIMAL(24, 8) NOT NULL DEFAULT 0.00000000 COMMENT '平仓时累计扣除/收取的资金费 (USDT)' AFTER `fee`,
    ADD COLUMN `net_realized_pnl` DECIMAL(24, 8) NOT NULL DEFAULT 0.00000000 COMMENT '净实现盈亏 (USDT)' AFTER `realized_pnl`,
    ADD COLUMN `net_realized_pnl_pct` DECIMAL(10, 4) NOT NULL DEFAULT 0.0000 COMMENT '净实现收益率' AFTER `realized_pnl_pct`;
