-- V3: 为交易持仓表增加开仓决策原因及大模型相关信息字段
ALTER TABLE `t_trading_position`
    ADD COLUMN `open_reason` TEXT COMMENT '开仓决策原因与LLM分析依据',
    ADD COLUMN `llm_provider` VARCHAR(64) COMMENT '决策大模型标识',
    ADD COLUMN `confidence` INT COMMENT '开单决策置信度 (0-100)',
    ADD COLUMN `market_regime` VARCHAR(64) COMMENT '决策时市场体制分类',
    ADD COLUMN `risk_warning` TEXT COMMENT '决策时大模型风险提示';
