-- 新增喂给大模型的K线周期组合配置字段
ALTER TABLE `t_strategy_config`
    ADD COLUMN `kline_timeframes` VARCHAR(64) NOT NULL DEFAULT '15m,1h,4h' COMMENT '喂给大模型的K线周期组合逗号分隔 (1m,5m,15m,1h,4h,1d)' AFTER `llm_provider`;

UPDATE `t_strategy_config`
SET `kline_timeframes` = '15m,1h,4h'
WHERE `id` = 1 AND (`kline_timeframes` IS NULL OR `kline_timeframes` = '');
