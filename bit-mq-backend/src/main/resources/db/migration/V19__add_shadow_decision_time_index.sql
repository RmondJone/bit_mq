-- V19: 为 LLM 影子决策表补充 (decision, create_time) 联合索引
-- 背景: 影子评估已改为只记录方向性决策 (BUY_LONG/SELL_SHORT)，总览/列表按 decision + create_time 查询；
--       补充联合索引，避免数据量增长后出现全表扫描与文件排序。
-- 说明: 幂等，索引已存在则跳过。

SET @idx_exists := (
    SELECT COUNT(*)
    FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 't_llm_shadow_decision'
      AND INDEX_NAME = 'idx_shadow_decision_time'
);

SET @ddl := IF(
    @idx_exists > 0,
    'SELECT 1',
    'ALTER TABLE `t_llm_shadow_decision` ADD KEY `idx_shadow_decision_time` (`decision`, `create_time`)'
);

PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
