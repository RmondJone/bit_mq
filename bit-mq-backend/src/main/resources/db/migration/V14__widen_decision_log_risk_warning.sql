-- V14: 将大模型决策日志表 risk_warning 扩容为 TEXT，避免详细风控说明超过 512 字符触发 MySQL 截断异常
ALTER TABLE `t_llm_decision_log`
    MODIFY COLUMN `risk_warning` TEXT COMMENT '大模型给出的风险提示';
