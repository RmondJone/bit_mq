-- 添加最大允许同时持仓数量配置字段
ALTER TABLE `t_strategy_config` ADD COLUMN `max_active_positions` INT NOT NULL DEFAULT 3 COMMENT '最大允许同时持仓数量 (默认 3)' AFTER `target_symbols`;
