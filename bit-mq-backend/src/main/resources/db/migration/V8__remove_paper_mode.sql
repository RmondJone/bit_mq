-- V8: 移除系统内置模拟模式（Paper Mode），只保留实盘交易所通道（含交易所官方测试网/模拟盘）

DELETE FROM `t_exchange_account` WHERE `exchange_type` = 'PAPER';
DELETE FROM `t_trading_position` WHERE `exchange_type` = 'PAPER';
DELETE FROM `t_trade_order` WHERE `exchange_type` = 'PAPER';

DROP PROCEDURE IF EXISTS `sp_drop_col_if_exists`;
DELIMITER $$
CREATE PROCEDURE `sp_drop_col_if_exists`(IN tbl_name VARCHAR(64), IN col_name VARCHAR(64))
BEGIN
    IF EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = tbl_name AND COLUMN_NAME = col_name
    ) THEN
        SET @ddl = CONCAT('ALTER TABLE `', tbl_name, '` DROP COLUMN `', col_name, '`');
        PREPARE stmt FROM @ddl;
        EXECUTE stmt;
        DEALLOCATE PREPARE stmt;
    END IF;
END$$
DELIMITER ;

CALL `sp_drop_col_if_exists`('t_exchange_account', 'is_paper_trading');
CALL `sp_drop_col_if_exists`('t_strategy_config', 'is_paper_mode');
CALL `sp_drop_col_if_exists`('t_trade_order', 'is_paper');

DROP PROCEDURE IF EXISTS `sp_drop_col_if_exists`;
