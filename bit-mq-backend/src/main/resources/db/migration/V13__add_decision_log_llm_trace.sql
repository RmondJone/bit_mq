-- V13: 为大模型决策日志表增加发送给LLM的完整提示词与原始分析返回内容字段
ALTER TABLE `t_llm_decision_log`
    ADD COLUMN `llm_prompt` MEDIUMTEXT NULL COMMENT '发送给LLM的完整提示词' AFTER `risk_intercept_reason`,
    ADD COLUMN `llm_raw_response` MEDIUMTEXT NULL COMMENT 'LLM分析的原始返回内容' AFTER `llm_prompt`;
