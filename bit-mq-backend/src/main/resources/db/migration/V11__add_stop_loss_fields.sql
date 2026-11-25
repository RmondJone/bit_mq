-- V11: 为实盘持仓表增加交易所同步止损价格、止损条件单ID与同步状态字段
ALTER TABLE `t_trading_position`
    ADD COLUMN `stop_loss_price` DECIMAL(24, 8) NULL COMMENT '交易所同步止损触发价格' AFTER `liquidation_price`,
    ADD COLUMN `stop_loss_order_id` VARCHAR(64) NULL COMMENT '交易所止损条件单ID' AFTER `stop_loss_price`,
    ADD COLUMN `exchange_sl_synced` TINYINT(1) NOT NULL DEFAULT 0 COMMENT '是否已同步止损至交易所: 0-未同步, 1-已同步' AFTER `stop_loss_order_id`;
