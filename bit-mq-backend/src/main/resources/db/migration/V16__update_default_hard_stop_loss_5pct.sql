-- V16: 将策略默认硬止损阈值调整为 5.0% (0.0500) 保证金净亏损上限
ALTER TABLE `t_strategy_config`
    MODIFY COLUMN `hard_stop_loss_pct` DECIMAL(6, 4) NOT NULL DEFAULT 0.0500 COMMENT '硬止损阈值 (默认 5%)';

UPDATE `t_strategy_config`
SET `hard_stop_loss_pct` = 0.0500
WHERE `id` = 1;
