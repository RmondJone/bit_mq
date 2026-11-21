-- 比特币合约智能量化交易系统 (BitQuant) 数据库初始化脚本
-- 版本: V1__init_quant_schema.sql

-- 1. 系统动态配置表 (用于网页端在线配置大模型Key、交易所Key等)
CREATE TABLE IF NOT EXISTS `t_system_config` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `config_group` VARCHAR(64) NOT NULL COMMENT '配置分组: EXCHANGE, LLM, STRATEGY, RISK, NOTIFICATION',
    `config_key` VARCHAR(128) NOT NULL UNIQUE COMMENT '配置项键名',
    `config_value` TEXT NOT NULL COMMENT '配置项值 (敏感信息采用 AES-256 加密)',
    `is_encrypted` TINYINT(1) DEFAULT 0 COMMENT '是否加密: 0-明文, 1-密文',
    `description` VARCHAR(255) COMMENT '配置项说明',
    `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='系统运行时动态配置表';

-- 2. 交易所账户凭证表 (币安、欧易、Bybit、模拟仓)
CREATE TABLE IF NOT EXISTS `t_exchange_account` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `exchange_type` VARCHAR(32) NOT NULL COMMENT '交易所: BINANCE, OKX, BYBIT, PAPER',
    `account_name` VARCHAR(64) NOT NULL COMMENT '账户别名',
    `api_key` VARCHAR(255) COMMENT 'API Key (AES加密)',
    `secret_key` VARCHAR(512) COMMENT 'Secret Key (AES加密)',
    `passphrase` VARCHAR(255) COMMENT 'Passphrase (OKX需要, AES加密)',
    `is_testnet` TINYINT(1) DEFAULT 0 COMMENT '是否测试网: 0-主网, 1-测试网',
    `is_paper_trading` TINYINT(1) DEFAULT 1 COMMENT '是否模拟仓: 0-实盘, 1-模拟盘',
    `balance_usdt` DECIMAL(24, 8) NOT NULL DEFAULT 10000.00000000 COMMENT '总权益 USDT',
    `available_balance_usdt` DECIMAL(24, 8) NOT NULL DEFAULT 10000.00000000 COMMENT '可用余额 USDT',
    `status` VARCHAR(32) NOT NULL DEFAULT 'ACTIVE' COMMENT '状态: ACTIVE, INACTIVE, ERROR',
    `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='交易所账户表';

-- 3. 策略运行参数配置表
CREATE TABLE IF NOT EXISTS `t_strategy_config` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `strategy_name` VARCHAR(64) NOT NULL COMMENT '策略名称',
    `status` VARCHAR(32) NOT NULL DEFAULT 'STOPPED' COMMENT '状态: RUNNING, PAUSED, STOPPED, EMERGENCY_KILL',
    `target_symbols` VARCHAR(255) NOT NULL DEFAULT 'BTCUSDT,ETHUSDT,SOLUSDT' COMMENT '候选币种列表逗号分隔',
    `active_symbol` VARCHAR(32) NOT NULL DEFAULT 'BTCUSDT' COMMENT '当前操作币种',
    `leverage` INT NOT NULL DEFAULT 5 COMMENT '默认杠杆倍数',
    `margin_mode` VARCHAR(16) NOT NULL DEFAULT 'ISOLATED' COMMENT '保证金模式: ISOLATED(逐仓), CROSS(全仓)',
    `ladder_step_pct` DECIMAL(6, 4) NOT NULL DEFAULT 0.1000 COMMENT '阶梯保盈步长 (默认 10%)',
    `retrace_count_limit` INT NOT NULL DEFAULT 2 COMMENT '连续回退容忍次数 (默认 2次)',
    `hard_stop_loss_pct` DECIMAL(6, 4) NOT NULL DEFAULT 0.1000 COMMENT '硬止损阈值 (默认 10%)',
    `llm_provider` VARCHAR(32) NOT NULL DEFAULT 'DEEPSEEK' COMMENT '大模型提供商: DEEPSEEK, OPENAI, CLAUDE, GEMINI',
    `is_paper_mode` TINYINT(1) NOT NULL DEFAULT 1 COMMENT '是否模拟仓运行: 1-是, 0-实盘',
    `circuit_breaker_active` TINYINT(1) NOT NULL DEFAULT 0 COMMENT '黑天鹅熔断状态: 0-正常, 1-熔断防守',
    `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='策略运行参数表';

-- 4. 实时活动持仓记录表
CREATE TABLE IF NOT EXISTS `t_trading_position` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `exchange_type` VARCHAR(32) NOT NULL COMMENT '交易所类型',
    `symbol` VARCHAR(32) NOT NULL COMMENT '合约交易对代码',
    `side` VARCHAR(16) NOT NULL COMMENT '持仓方向: LONG, SHORT',
    `entry_price` DECIMAL(24, 8) NOT NULL COMMENT '开仓均价',
    `mark_price` DECIMAL(24, 8) NOT NULL COMMENT '当前最新标记价格',
    `quantity` DECIMAL(24, 8) NOT NULL COMMENT '持仓张数/数量',
    `margin_amount` DECIMAL(24, 8) NOT NULL COMMENT '占用保证金 (USDT)',
    `leverage` INT NOT NULL DEFAULT 5 COMMENT '杠杆倍数',
    `liquidation_price` DECIMAL(24, 8) COMMENT '强平预估价格',
    `unrealized_pnl` DECIMAL(24, 8) NOT NULL DEFAULT 0.00000000 COMMENT '未实现盈亏 (USDT)',
    `unrealized_pnl_pct` DECIMAL(10, 4) NOT NULL DEFAULT 0.0000 COMMENT '未实现收益率 (如 0.1250 表示 12.5%)',
    `peak_pnl_pct` DECIMAL(10, 4) NOT NULL DEFAULT 0.0000 COMMENT '历史最高未实现收益率',
    `highest_ladder_tier` DECIMAL(10, 4) NOT NULL DEFAULT 0.0000 COMMENT '当前已锁定的阶梯档位 (如 0.10, 0.20, 0.30)',
    `retrace_count` INT NOT NULL DEFAULT 0 COMMENT '当前档位连续跌破计数 (满 2 次触发平仓)',
    `status` VARCHAR(32) NOT NULL DEFAULT 'OPEN' COMMENT '状态: OPEN(持仓), CLOSING(平仓中), CLOSED(已平仓)',
    `open_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '开仓时间',
    `close_time` DATETIME COMMENT '平仓时间',
    `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='交易持仓表';

-- 5. 交易订单历史流水表
CREATE TABLE IF NOT EXISTS `t_trade_order` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `exchange_type` VARCHAR(32) NOT NULL COMMENT '交易所类型',
    `symbol` VARCHAR(32) NOT NULL COMMENT '交易对',
    `order_id` VARCHAR(64) NOT NULL COMMENT '交易所订单ID',
    `client_order_id` VARCHAR(64) COMMENT '系统自定义客户端订单ID',
    `side` VARCHAR(16) NOT NULL COMMENT '买卖方向: BUY, SELL',
    `position_side` VARCHAR(16) NOT NULL COMMENT '持仓方向: LONG, SHORT',
    `action` VARCHAR(16) NOT NULL COMMENT '动作: OPEN(开仓), CLOSE(平仓)',
    `order_type` VARCHAR(32) NOT NULL DEFAULT 'MARKET' COMMENT '订单类型: MARKET, LIMIT, STOP_MARKET',
    `price` DECIMAL(24, 8) NOT NULL COMMENT '成交均价',
    `quantity` DECIMAL(24, 8) NOT NULL COMMENT '成交数量',
    `fee` DECIMAL(24, 8) NOT NULL DEFAULT 0.00000000 COMMENT '手续费 (USDT)',
    `realized_pnl` DECIMAL(24, 8) NOT NULL DEFAULT 0.00000000 COMMENT '平仓实现盈亏 (USDT)',
    `realized_pnl_pct` DECIMAL(10, 4) NOT NULL DEFAULT 0.0000 COMMENT '平仓实现收益率',
    `trigger_reason` VARCHAR(64) NOT NULL COMMENT '触发原因: STOP_LOSS_10, LADDER_TAKE_PROFIT, MANUAL_KILL, AI_DECISION, BLACK_SWAN_CIRCUIT',
    `status` VARCHAR(32) NOT NULL DEFAULT 'FILLED' COMMENT '订单状态: FILLED, CANCELLED',
    `is_paper` TINYINT(1) NOT NULL DEFAULT 1 COMMENT '是否模拟盘: 1-是, 0-实盘',
    `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '下单时间'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='交易订单历史流水表';

-- 6. 大模型量化决策日志表
CREATE TABLE IF NOT EXISTS `t_llm_decision_log` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `provider` VARCHAR(32) NOT NULL COMMENT '模型服务商: DEEPSEEK, OPENAI, CLAUDE, GEMINI',
    `model_name` VARCHAR(64) NOT NULL COMMENT '模型名称 (如 deepseek-chat, gpt-4o)',
    `symbol` VARCHAR(32) NOT NULL COMMENT '分析的目标币种',
    `market_context_json` TEXT COMMENT '输入的指标与盘口快照 JSON',
    `decision` VARCHAR(16) NOT NULL COMMENT '决策输出: BUY_LONG, SELL_SHORT, HOLD, CLOSE',
    `confidence` INT NOT NULL DEFAULT 0 COMMENT '置信度得分 (0-100)',
    `reasoning` TEXT COMMENT '大模型核心推演分析依据',
    `risk_warning` VARCHAR(512) COMMENT '大模型给出的风险提示',
    `passed_risk_guard` TINYINT(1) NOT NULL DEFAULT 1 COMMENT '是否通过系统风控门禁: 1-放行, 0-拦截',
    `risk_intercept_reason` VARCHAR(255) COMMENT '拦截原因说明',
    `latency_ms` BIGINT COMMENT '大模型推理耗时 (毫秒)',
    `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '决策时间'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='大模型量化决策日志表';

-- 插入默认系统配置初始化数据
INSERT INTO `t_system_config` (`config_group`, `config_key`, `config_value`, `is_encrypted`, `description`) VALUES
('LLM', 'DEEPSEEK_API_KEY', '', 0, 'DeepSeek API Key'),
('LLM', 'DEEPSEEK_BASE_URL', 'https://api.deepseek.com/v1', 0, 'DeepSeek API 基础地址'),
('LLM', 'DEEPSEEK_MODEL_NAME', 'deepseek-chat', 0, 'DeepSeek 选用模型'),
('LLM', 'OPENAI_API_KEY', '', 0, 'OpenAI API Key'),
('LLM', 'OPENAI_BASE_URL', 'https://api.openai.com/v1', 0, 'OpenAI API 基础地址'),
('LLM', 'OPENAI_MODEL_NAME', 'gpt-4o', 0, 'OpenAI 选用模型'),
('LLM', 'CLAUDE_API_KEY', '', 0, 'Claude API Key'),
('LLM', 'CLAUDE_BASE_URL', 'https://api.anthropic.com/v1', 0, 'Claude API 基础地址'),
('LLM', 'CLAUDE_MODEL_NAME', 'claude-3-5-sonnet-20241022', 0, 'Claude 选用模型'),
('LLM', 'GEMINI_API_KEY', '', 0, 'Google Gemini API Key'),
('LLM', 'GEMINI_BASE_URL', 'https://generativelanguage.googleapis.com', 0, 'Gemini 基础地址'),
('LLM', 'GEMINI_MODEL_NAME', 'gemini-1.5-pro', 0, 'Gemini 选用模型'),
('LLM', 'MINIMAX_API_KEY', '', 0, 'Minimax API Key'),
('LLM', 'MINIMAX_BASE_URL', 'https://api.minimax.chat/v1', 0, 'Minimax API 基础地址'),
('LLM', 'MINIMAX_MODEL_NAME', 'MiniMax-Text-01', 0, 'Minimax 选用模型'),
('LLM', 'KIMI_API_KEY', '', 0, 'Kimi (Moonshot) API Key'),
('LLM', 'KIMI_BASE_URL', 'https://api.moonshot.cn/v1', 0, 'Kimi API 基础地址'),
('LLM', 'KIMI_MODEL_NAME', 'moonshot-v1-8k', 0, 'Kimi 选用模型'),
('LLM', 'GLM_API_KEY', '', 0, '智谱 GLM API Key'),
('LLM', 'GLM_BASE_URL', 'https://open.bigmodel.cn/api/paas/v4', 0, 'GLM API 基础地址'),
('LLM', 'GLM_MODEL_NAME', 'glm-4-flash', 0, 'GLM 选用模型')
ON DUPLICATE KEY UPDATE `config_key` = `config_key`;

-- 插入默认策略配置
INSERT INTO `t_strategy_config` (`id`, `strategy_name`, `status`, `target_symbols`, `active_symbol`, `leverage`, `margin_mode`, `ladder_step_pct`, `retrace_count_limit`, `hard_stop_loss_pct`, `llm_provider`, `is_paper_mode`, `circuit_breaker_active`) VALUES
(1, 'BitQuant 动量与大模型阶梯保盈策略', 'STOPPED', 'BTCUSDT,ETHUSDT,SOLUSDT,BNBUSDT,DOGEUSDT', 'BTCUSDT', 5, 'ISOLATED', 0.1000, 2, 0.1000, 'DEEPSEEK', 1, 0)
ON DUPLICATE KEY UPDATE `strategy_name` = `strategy_name`;

-- 插入模拟仓默认账户
INSERT INTO `t_exchange_account` (`id`, `exchange_type`, `account_name`, `is_testnet`, `is_paper_trading`, `balance_usdt`, `available_balance_usdt`, `status`) VALUES
(1, 'PAPER', '高保真模拟主账户', 0, 1, 10000.00000000, 10000.00000000, 'ACTIVE')
ON DUPLICATE KEY UPDATE `exchange_type` = `exchange_type`;
