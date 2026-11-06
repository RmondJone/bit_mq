-- Flyway 初始化脚本 V1
-- 基础脚手架数据库结构
CREATE DATABASE IF NOT EXISTS bit_mq
    DEFAULT CHARACTER SET utf8mb4
    DEFAULT COLLATE utf8mb4_unicode_ci;

USE bit_mq;

-- ----------------------------
-- Table structure for user
-- ----------------------------
CREATE TABLE IF NOT EXISTS `user` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `user_id` VARCHAR(32) NOT NULL COMMENT '用户唯一标识(USR开头)',
    `username` VARCHAR(50) NOT NULL COMMENT '用户名(唯一)',
    `email` VARCHAR(100) NOT NULL COMMENT '邮箱(唯一)',
    `phone` VARCHAR(20) DEFAULT NULL COMMENT '手机号(唯一,可为空)',
    `password` VARCHAR(255) NOT NULL COMMENT '加密密码',
    `status` TINYINT NOT NULL DEFAULT 0 COMMENT '状态: 0正常, 1禁用',
    `role` TINYINT NOT NULL DEFAULT 0 COMMENT '角色: 0普通用户, 1管理员',
    `avatar` VARCHAR(500) DEFAULT NULL COMMENT '头像URL',
    `bio` VARCHAR(500) DEFAULT NULL COMMENT '用户简介',
    `github_id` VARCHAR(100) DEFAULT NULL COMMENT 'Github ID',
    `github_login` VARCHAR(100) DEFAULT NULL COMMENT 'Github Login',
    `two_factor_enabled` TINYINT NOT NULL DEFAULT 0 COMMENT '是否开启双因素认证',
    `two_factor_secret` VARCHAR(64) DEFAULT NULL COMMENT '双因素认证密钥',
    `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted` TINYINT NOT NULL DEFAULT 0 COMMENT '是否删除: 0未删除, 1已删除',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_user_id_deleted` (`user_id`, `deleted`),
    UNIQUE KEY `uk_username_deleted` (`username`, `deleted`),
    UNIQUE KEY `uk_email_deleted` (`email`, `deleted`),
    UNIQUE KEY `uk_phone_deleted` (`phone`, `deleted`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户表';

-- ----------------------------
-- Table structure for auth_code
-- ----------------------------
CREATE TABLE IF NOT EXISTS `auth_code` (
    `id` BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    `type` VARCHAR(10) NOT NULL COMMENT '类型: email/phone',
    `value` VARCHAR(100) NOT NULL COMMENT '邮箱或手机号',
    `code` VARCHAR(10) NOT NULL COMMENT '验证码',
    `expire_time` DATETIME NOT NULL COMMENT '过期时间',
    `used` TINYINT NOT NULL DEFAULT 0 COMMENT '是否已使用: 0未使用, 1已使用',
    `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    KEY `idx_type_value` (`type`, `value`),
    KEY `idx_expire_time` (`expire_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='验证码记录表';

-- ----------------------------
-- Table structure for user_block
-- ----------------------------
CREATE TABLE IF NOT EXISTS `user_block` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `user_id` VARCHAR(50) NOT NULL COMMENT '被封禁的用户ID',
    `operator_id` VARCHAR(50) NOT NULL COMMENT '操作人ID',
    `block_reason` VARCHAR(255) NOT NULL COMMENT '封禁原因',
    `block_end_time` DATETIME DEFAULT NULL COMMENT '封禁结束时间，NULL表示永久',
    `status` TINYINT NOT NULL DEFAULT 1 COMMENT '状态：1有效，0已解除',
    `unblock_reason` VARCHAR(255) DEFAULT NULL COMMENT '解封原因',
    `unblock_operator_id` VARCHAR(50) DEFAULT NULL COMMENT '解封操作人ID',
    `unblock_time` DATETIME DEFAULT NULL COMMENT '解封时间',
    `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_user_id` (`user_id`),
    KEY `idx_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户封禁记录表';

-- ----------------------------
-- Table structure for abnormal_activity
-- ----------------------------
CREATE TABLE IF NOT EXISTS `abnormal_activity` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `user_id` VARCHAR(50) NOT NULL COMMENT '用户ID',
    `activity_type` VARCHAR(50) NOT NULL COMMENT '活动类型（例如：LOGIN_FAILURE_EXCEEDED）',
    `ip_address` VARCHAR(50) DEFAULT NULL COMMENT 'IP地址',
    `user_agent` VARCHAR(500) DEFAULT NULL COMMENT 'User Agent',
    `description` VARCHAR(255) DEFAULT NULL COMMENT '详细描述',
    `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    KEY `idx_user_id` (`user_id`),
    KEY `idx_create_time` (`create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户异常活动记录表';

-- ----------------------------
-- 初始化用户数据
-- ----------------------------
INSERT INTO `user` (`user_id`, `username`, `email`, `phone`, `password`, `status`, `role`) VALUES
('USR00000001', 'admin', 'admin@example.com', '13800138000', '$2a$10$N.zmdr9k7uOCQb376NoUnuTJ8iAt6Z5EHsM8lE9lBOsl7iAt6Z5EH', 0, 1);
-- 密码是: password123

