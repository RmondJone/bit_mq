-- 新增单仓最低开仓金额字段，并更新默认最大持仓数（幂等保护，兼容历史初始化库）
ALTER TABLE `t_strategy_config`
    MODIFY COLUMN `max_active_positions` INT NOT NULL DEFAULT 2 COMMENT '最大允许同时持仓数量 (默认 2)';

DROP PROCEDURE IF EXISTS `sp_add_col_if_not_exists_v6`;
DELIMITER $$
CREATE PROCEDURE `sp_add_col_if_not_exists_v6`()
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME = 't_strategy_config'
          AND COLUMN_NAME = 'min_margin_amount'
    ) THEN
        ALTER TABLE `t_strategy_config`
            ADD COLUMN `min_margin_amount` DECIMAL(12, 2) NOT NULL DEFAULT 10.00 COMMENT '单仓最低保证金 (USDT, 默认 10.00)' AFTER `max_active_positions`;
    END IF;
END$$
DELIMITER ;

CALL `sp_add_col_if_not_exists_v6`();
DROP PROCEDURE IF EXISTS `sp_add_col_if_not_exists_v6`;

UPDATE `t_strategy_config`
SET `max_active_positions` = 2, `min_margin_amount` = 10.00
WHERE `id` = 1;
