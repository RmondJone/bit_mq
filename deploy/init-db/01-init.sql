-- 比特币合约智能量化交易系统 (BitQuant) MySQL 容器初始化脚本
-- 说明: 业务表结构与初始配置由后端 Flyway (classpath:db/migration/V1__*.sql ~ V15__*.sql) 统一管理，
--       此处不再预先创建业务表，避免与 Flyway baseline 及后续增量迁移 (V5/V6/V7/V10 等) 发生列冲突。

SET NAMES utf8mb4;
