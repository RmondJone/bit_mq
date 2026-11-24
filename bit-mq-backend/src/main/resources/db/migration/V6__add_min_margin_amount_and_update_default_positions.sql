-- 新增单仓最低开仓金额字段，并更新默认最大持仓数
ALTER TABLE `t_strategy_config` 
    MODIFY COLUMN `max_active_positions` INT NOT NULL DEFAULT 2 COMMENT '最大允许同时持仓数量 (默认 2)';

ALTER TABLE `t_strategy_config` 
    ADD COLUMN `min_margin_amount` DECIMAL(12, 2) NOT NULL DEFAULT 10.00 COMMENT '单仓最低保证金 (USDT, 默认 10.00)' AFTER `max_active_positions`;

UPDATE `t_strategy_config` 
SET `max_active_positions` = 2, `min_margin_amount` = 10.00 
WHERE `id` = 1;
