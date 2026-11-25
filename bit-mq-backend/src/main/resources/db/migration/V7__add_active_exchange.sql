-- 新增当前激活接入的实盘交易所字段 (单选: BINANCE, OKX, BYBIT)
ALTER TABLE `t_strategy_config`
    ADD COLUMN `active_exchange` VARCHAR(32) NULL COMMENT '当前激活接入的实盘交易所: BINANCE, OKX, BYBIT' AFTER `llm_provider`;
