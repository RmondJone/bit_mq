-- V15: 新增系统管理员用户与 2FA 双重认证表
CREATE TABLE IF NOT EXISTS `t_sys_user` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    `username` VARCHAR(64) NOT NULL UNIQUE COMMENT '管理员用户名',
    `password_hash` VARCHAR(255) NOT NULL COMMENT 'BCrypt 密码哈希',
    `totp_secret` VARCHAR(255) NULL COMMENT '2FA TOTP 密钥 (AES-256-GCM 加密)',
    `totp_enabled` TINYINT(1) NOT NULL DEFAULT 0 COMMENT '是否启用 2FA: 0-未启用, 1-已启用',
    `token_version` INT NOT NULL DEFAULT 1 COMMENT '令牌版本号 (改密或全局登出时递增)',
    `last_login_time` DATETIME NULL COMMENT '最后登录时间',
    `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='系统管理员用户与2FA认证表';
