-- 注释：为大模型决策推演历史日志表补充高性能查询与排序复合索引
-- 时间：2026/11/23
-- 作者：BitQuant

ALTER TABLE `t_llm_decision_log`
    ADD INDEX `idx_create_time` (`create_time` DESC),
    ADD INDEX `idx_symbol_create_time` (`symbol`, `create_time` DESC),
    ADD INDEX `idx_decision_create_time` (`decision`, `create_time` DESC);
