-- V9: 为历史交易订单表补充开仓均价字段与多条件分页查询索引

ALTER TABLE `t_trade_order`
    ADD COLUMN `entry_price` DECIMAL(24, 8) NULL COMMENT '开仓均价' AFTER `order_type`,
    ADD INDEX `idx_trade_order_create_time` (`create_time` DESC),
    ADD INDEX `idx_trade_order_symbol_time` (`symbol`, `create_time` DESC),
    ADD INDEX `idx_trade_order_action_side_time` (`action`, `position_side`, `create_time` DESC);

-- 开仓订单的开仓均价即成交均价
UPDATE `t_trade_order`
SET `entry_price` = `price`
WHERE `action` = 'OPEN' AND `entry_price` IS NULL;

-- 回填历史平仓订单对应的持仓开仓均价
UPDATE `t_trade_order` c
SET c.`entry_price` = (
    SELECT p.`entry_price`
    FROM `t_trading_position` p
    WHERE p.`symbol` = c.`symbol`
      AND p.`side` = c.`position_side`
      AND p.`exchange_type` = c.`exchange_type`
      AND p.`status` = 'CLOSED'
      AND p.`open_time` <= c.`create_time`
      AND (p.`close_time` IS NULL OR ABS(TIMESTAMPDIFF(SECOND, p.`close_time`, c.`create_time`)) <= 120)
    ORDER BY ABS(TIMESTAMPDIFF(SECOND, COALESCE(p.`close_time`, p.`open_time`), c.`create_time`)) ASC
    LIMIT 1
)
WHERE c.`action` = 'CLOSE' AND c.`entry_price` IS NULL;
