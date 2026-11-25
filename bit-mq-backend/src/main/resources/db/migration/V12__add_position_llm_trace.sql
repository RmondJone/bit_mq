-- V12: 为实盘持仓表增加开仓时发送给大模型的提示词与大模型原始返回内容字段
ALTER TABLE `t_trading_position`
    ADD COLUMN `llm_prompt` MEDIUMTEXT NULL COMMENT '开仓时发送给LLM的完整提示词' AFTER `risk_warning`,
    ADD COLUMN `llm_raw_response` MEDIUMTEXT NULL COMMENT '开仓时LLM分析的原始返回内容' AFTER `llm_prompt`;
