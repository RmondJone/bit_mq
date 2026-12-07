-- V18: 补齐 t_llm_shadow_decision 的后续收益/评估字段
-- 背景: 旧版 V17 可能已经建过该表但缺少 forward_* / correct_* / evaluated_time，
--       Flyway 在 validate-on-migrate=false 下不会重跑已应用的 V17，因此用 V18 幂等补列。
-- 说明: 只加列，不删数据；列已存在则跳过。

DROP PROCEDURE IF EXISTS `sp_add_shadow_forward_cols`;
DELIMITER $$
CREATE PROCEDURE `sp_add_shadow_forward_cols`()
BEGIN
    IF EXISTS (
        SELECT 1 FROM information_schema.TABLES
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME = 't_llm_shadow_decision'
    ) THEN
        IF NOT EXISTS (
            SELECT 1 FROM information_schema.COLUMNS
            WHERE TABLE_SCHEMA = DATABASE()
              AND TABLE_NAME = 't_llm_shadow_decision'
              AND COLUMN_NAME = 'forward_1h_pct'
        ) THEN
            ALTER TABLE `t_llm_shadow_decision`
                ADD COLUMN `forward_1h_pct` DECIMAL(12,8) DEFAULT NULL COMMENT '1h 后方向收益 (比例, 空头已取正)';
        END IF;

        IF NOT EXISTS (
            SELECT 1 FROM information_schema.COLUMNS
            WHERE TABLE_SCHEMA = DATABASE()
              AND TABLE_NAME = 't_llm_shadow_decision'
              AND COLUMN_NAME = 'forward_4h_pct'
        ) THEN
            ALTER TABLE `t_llm_shadow_decision`
                ADD COLUMN `forward_4h_pct` DECIMAL(12,8) DEFAULT NULL COMMENT '4h 后方向收益';
        END IF;

        IF NOT EXISTS (
            SELECT 1 FROM information_schema.COLUMNS
            WHERE TABLE_SCHEMA = DATABASE()
              AND TABLE_NAME = 't_llm_shadow_decision'
              AND COLUMN_NAME = 'forward_24h_pct'
        ) THEN
            ALTER TABLE `t_llm_shadow_decision`
                ADD COLUMN `forward_24h_pct` DECIMAL(12,8) DEFAULT NULL COMMENT '24h 后方向收益';
        END IF;

        IF NOT EXISTS (
            SELECT 1 FROM information_schema.COLUMNS
            WHERE TABLE_SCHEMA = DATABASE()
              AND TABLE_NAME = 't_llm_shadow_decision'
              AND COLUMN_NAME = 'correct_1h'
        ) THEN
            ALTER TABLE `t_llm_shadow_decision`
                ADD COLUMN `correct_1h` TINYINT(1) DEFAULT NULL COMMENT '1h 方向是否正确';
        END IF;

        IF NOT EXISTS (
            SELECT 1 FROM information_schema.COLUMNS
            WHERE TABLE_SCHEMA = DATABASE()
              AND TABLE_NAME = 't_llm_shadow_decision'
              AND COLUMN_NAME = 'correct_4h'
        ) THEN
            ALTER TABLE `t_llm_shadow_decision`
                ADD COLUMN `correct_4h` TINYINT(1) DEFAULT NULL COMMENT '4h 方向是否正确';
        END IF;

        IF NOT EXISTS (
            SELECT 1 FROM information_schema.COLUMNS
            WHERE TABLE_SCHEMA = DATABASE()
              AND TABLE_NAME = 't_llm_shadow_decision'
              AND COLUMN_NAME = 'correct_24h'
        ) THEN
            ALTER TABLE `t_llm_shadow_decision`
                ADD COLUMN `correct_24h` TINYINT(1) DEFAULT NULL COMMENT '24h 方向是否正确';
        END IF;

        IF NOT EXISTS (
            SELECT 1 FROM information_schema.COLUMNS
            WHERE TABLE_SCHEMA = DATABASE()
              AND TABLE_NAME = 't_llm_shadow_decision'
              AND COLUMN_NAME = 'evaluated_time'
        ) THEN
            ALTER TABLE `t_llm_shadow_decision`
                ADD COLUMN `evaluated_time` DATETIME DEFAULT NULL COMMENT '影子评估完成时间';
        END IF;

        IF NOT EXISTS (
            SELECT 1 FROM information_schema.STATISTICS
            WHERE TABLE_SCHEMA = DATABASE()
              AND TABLE_NAME = 't_llm_shadow_decision'
              AND INDEX_NAME = 'idx_shadow_evaluated'
        ) THEN
            ALTER TABLE `t_llm_shadow_decision`
                ADD KEY `idx_shadow_evaluated` (`evaluated_time`);
        END IF;
    END IF;
END$$
DELIMITER ;

CALL `sp_add_shadow_forward_cols`();
DROP PROCEDURE IF EXISTS `sp_add_shadow_forward_cols`;
