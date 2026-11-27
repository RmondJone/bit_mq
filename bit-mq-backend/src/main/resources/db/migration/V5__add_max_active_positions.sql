-- 添加最大允许同时持仓数量配置字段（幂等保护，兼容历史初始化库）
DROP PROCEDURE IF EXISTS `sp_add_col_if_not_exists_v5`;
DELIMITER $$
CREATE PROCEDURE `sp_add_col_if_not_exists_v5`()
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME = 't_strategy_config'
          AND COLUMN_NAME = 'max_active_positions'
    ) THEN
        ALTER TABLE `t_strategy_config`
            ADD COLUMN `max_active_positions` INT NOT NULL DEFAULT 3 COMMENT '最大允许同时持仓数量 (默认 3)' AFTER `target_symbols`;
    END IF;
END$$
DELIMITER ;

CALL `sp_add_col_if_not_exists_v5`();
DROP PROCEDURE IF EXISTS `sp_add_col_if_not_exists_v5`;
