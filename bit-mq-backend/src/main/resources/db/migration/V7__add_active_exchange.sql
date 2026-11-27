-- 新增当前激活接入的实盘交易所字段 (单选: BINANCE, OKX, BYBIT)（幂等保护，兼容历史初始化库）
DROP PROCEDURE IF EXISTS `sp_add_col_if_not_exists_v7`;
DELIMITER $$
CREATE PROCEDURE `sp_add_col_if_not_exists_v7`()
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME = 't_strategy_config'
          AND COLUMN_NAME = 'active_exchange'
    ) THEN
        ALTER TABLE `t_strategy_config`
            ADD COLUMN `active_exchange` VARCHAR(32) NULL COMMENT '当前激活接入的实盘交易所: BINANCE, OKX, BYBIT' AFTER `llm_provider`;
    END IF;
END$$
DELIMITER ;

CALL `sp_add_col_if_not_exists_v7`();
DROP PROCEDURE IF EXISTS `sp_add_col_if_not_exists_v7`;
