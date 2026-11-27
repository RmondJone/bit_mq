-- 新增喂给大模型的K线周期组合配置字段（幂等保护，兼容历史初始化库）
DROP PROCEDURE IF EXISTS `sp_add_col_if_not_exists_v10`;
DELIMITER $$
CREATE PROCEDURE `sp_add_col_if_not_exists_v10`()
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME = 't_strategy_config'
          AND COLUMN_NAME = 'kline_timeframes'
    ) THEN
        ALTER TABLE `t_strategy_config`
            ADD COLUMN `kline_timeframes` VARCHAR(64) NOT NULL DEFAULT '15m,1h,4h' COMMENT '喂给大模型的K线周期组合逗号分隔 (1m,5m,15m,1h,4h,1d)' AFTER `llm_provider`;
    END IF;
END$$
DELIMITER ;

CALL `sp_add_col_if_not_exists_v10`();
DROP PROCEDURE IF EXISTS `sp_add_col_if_not_exists_v10`;

UPDATE `t_strategy_config`
SET `kline_timeframes` = '15m,1h,4h'
WHERE `id` = 1 AND (`kline_timeframes` IS NULL OR `kline_timeframes` = '');
