# 用户登录、首次强制初始化、2FA 双重认证与 Token 自动续签开发实施方案

> **执行说明**：本文档经用户审核通过后，按任务顺序分步实施。严格遵守项目 `AGENT.md` 规范：不编写测试代码、不运行测试命令、不擅自启动后台服务、不执行 `git commit`。

**Goal:** 为 BitQuant 量化交易终端接入完整的单管理员用户认证体系，实现首次进入强制初始化用户名密码、系统设置中修改用户名/密码、TOTP 2FA 双重认证绑定与登录强制校验、浏览器持久化双 Token（Access 2h + Refresh 7d）滑动自动续签，以及 HTTP API 与 WebSocket 遥测链路全量鉴权防护。

**Architecture:**
1. **数据与会话层**：新增 `t_sys_user` 表（Flyway `V15`），保存 BCrypt 密码哈希、AES-256-GCM 加密的 TOTP 密钥、`totp_enabled` 状态及 `token_version` 版本号；利用系统现有 Redis 承载 Refresh Token 滑动会话（7 天 TTL）、2FA 登录临时挑战令牌（5 分钟一次性）、2FA 绑定待确认临时密钥（10 分钟）及登录防爆破计数。
2. **后端鉴权层**：基于 Spring Security + `jjwt 0.12.3` 实现无状态 JWT 校验过滤器（`JwtAuthenticationFilter`），放行 `/api/auth/status`、`/api/auth/setup`、`/api/auth/login`、`/api/auth/login/2fa`、`/api/auth/refresh` 及 `/actuator/health`，其余 `/api/**` 与 `/ws/telemetry` 均强制校验有效 Access Token 与 `token_version`。
3. **前端守卫与续签层**：引入 `AuthProvider` + `AuthGate` 保护 `/`，`/brain-history`，`/order-history` 全部路由；浏览器 `localStorage` 缓存双 Token，`axios.ts` 通过单飞锁（Single-Flight Promise）在 Access Token 临近过期（剩余 < 15 分钟）或返回 `401` 时自动静默调用 `/api/auth/refresh` 换发新令牌并重试请求；若 Refresh Token 失效则清理缓存并跳转 `/login`。
4. **管理交互层**：新增 `/setup`（首次初始化）与 `/login`（含 2FA 二次验证）独立页面；在 `SystemSettingsModal` 中新增第 3 个页签 `账户安全与 2FA`（`AccountSecurityTab`），支持修改用户名/密码、生成本地二维码绑定/解绑 TOTP 2FA；在 `OverviewHeader` 增加当前用户标识与安全退出按钮。

**Tech Stack:**
- **后端**：Spring Boot 3.2.12、Java 17、Spring Security、MyBatis Plus 3.5.5、Flyway、MySQL 8.0、Redis 7、`jjwt 0.12.3`、`hutool-all 5.8.25`（Base32）、AES-256-GCM（复用 `AesCryptoUtil`）、BCrypt
- **前端**：Next.js 14 (App Router)、React 18、TypeScript、Axios、TailwindCSS、Lucide React、`qrcode`（本地生成 TOTP 二维码，不依赖第三方外链）

---

## Global Constraints（全局工程约束）

1. **接口规范**：后端所有新增接口仅允许使用 `GET` 和 `POST`，禁止在请求路径中拼接路径变量（PathVariable），禁止在 `POST` 接口中使用 `@RequestParam`，所有 `POST` 入参统一封装为 `@Valid @RequestBody` DTO。
2. **响应规范**：所有返回实体 DTO 均需标注 `@Schema` 注解，禁止直接返回 `Map`，统一包裹于 `Result<T>`。
3. **单管理员锁定**：系统仅允许初始化 1 个管理员账号；当 `t_sys_user` 已有记录时，`/api/auth/setup` 必须硬拒绝，不允许任何外部公开注册。
4. **工程执行规范（AGENT.md）**：禁止编写单元测试/集成测试文件，禁止执行 `./gradlew test` 或 `npm test`，禁止启动服务进程，仅在编码完成后执行 `./gradlew compileJava` 与 `npx tsc --noEmit && npm run build` 校验编译与类型正确性；禁止 `git commit`。
5. **健康检查兼容**：`deploy/docker-compose.yml` 依赖 `http://127.0.0.1:3301/actuator/health` 进行容器探活，必须确保 `/actuator/health` 在 `SecurityConfig` 中处于放行列表。

---

## 核心业务时序与边界设计

### 1. 首次进入与登录状态判定流程

```
浏览器访问任意页面 (/, /brain-history, /order-history)
   │
   ▼
GET /api/auth/status (携带本地缓存 Access Token，如有)
   ├── initialized == false
   │      └─► 强制跳转 /setup 页面（设置用户名、密码）
   │            └─► POST /api/auth/setup ─► 写入 t_sys_user + 签发双 Token ─► 进入系统面板
   │
   └── initialized == true
          ├── 本地有有效 Access Token（或 authenticated == true）
          │      └─► 直接进入系统面板 + 建连 /ws/telemetry?token=...
          │
          ├── 本地 Access Token 过期，但有 Refresh Token
          │      └─► 静默调用 POST /api/auth/refresh
          │            ├── 成功 ─► 更新双 Token（Refresh 7天滑动续签）─► 直接进入系统面板
          │            └── 失败（过期/吊销）─► 清空缓存 ─► 跳转 /login
          │
          └── 无本地 Token
                 └─► 跳转 /login
                       └─► POST /api/auth/login (username + password)
                             ├── totpEnabled == false ─► 签发双 Token ─► 进入系统面板
                             └── totpEnabled == true  ─► 返回 tempToken (5min) + requires2fa=true
                                                         └─► 输入 6 位 TOTP 验证码
                                                         └─► POST /api/auth/login/2fa
                                                               └─► 校验通过 ─► 签发双 Token ─► 进入系统面板
```

### 2. 双 Token 与 Redis 滑动续签设计

| 凭证 / 缓存 | 载体 | 有效期 | Redis Key 结构 | 作用与安全策略 |
|---|---|---|---|---|
| **Access Token** | JWT (`tokenType="ACCESS"`) | **2 小时** (7200s) | `bitmq:auth:tv:{uid}` -> `{tokenVersion}` (缓存版本号) | 每次 API 与 WS 握手校验签名、过期时间与 `tv == tokenVersion` |
| **Refresh Token** | JWT (`tokenType="REFRESH"`) | **7 天** (604800s) | `bitmq:auth:refresh:{uid}:{jti}` -> `{tokenVersion}` (TTL 7d) | 每次 `/api/auth/refresh` 校验后删除旧 `jti` 并签发新双 Token（Token Rotation），重置 7 天 TTL |
| **2FA 登录挑战令牌** | UUID / JWT (`PRE_AUTH_2FA`) | **5 分钟** (300s) | `bitmq:auth:2fa:challenge:{challengeId}` -> `{uid, failCount}` (TTL 5m) | 密码通过后下发，验证成功后立即删除（防重放）；单挑战连续输错 5 次立即作废 |
| **2FA 待绑定临时密钥** | Base32 密钥 | **10 分钟** (600s) | `bitmq:auth:2fa:setup:{uid}` -> `{encryptedSecret}` (TTL 10m) | 用户未完成扫码校验前不落库，避免半途取消导致账号异常 |
| **登录防爆破计数** | 失败次数 | **15 分钟** (900s) | `bitmq:auth:login-fail:{ip}` -> `{count}` (TTL 15m) | 15 分钟内连续密码错误 5 次锁定 15 分钟，登录成功清除 |

### 3. 需要重点关注的 5 类边界与失效场景

1. **并发请求触发重复刷新竞争（Token Rotation Race）**：前端打开仪表盘瞬间会并发发出 `getStrategyStatus`、`getCurrentPosition`、`getCurrentPositions`、`getLlmDecisionHistory` 多个请求；若此时 Access Token 刚过期，必须通过前端全局 `refreshPromise` 单飞锁确保仅发出一次 `/api/auth/refresh`，避免第二个请求携带已旋转作废的旧 Refresh Token 导致误登出。
2. **修改密码 / 用户名或主动退出后的全端失效**：调用 `/api/auth/password/update` 时递增 `t_sys_user.token_version`、同步刷新 Redis `bitmq:auth:tv:{uid}` 并扫描删除 `bitmq:auth:refresh:{uid}:*`，使其他已登录浏览器携带的 Access Token 与 Refresh Token 立即失效；同时为当前操作会话签发全新双 Token。
3. **WebSocket 握手鉴权与过期重连**：`/ws/telemetry` 通过 URL Query `?token=<accessToken>` 完成握手鉴权。当连接断开触发 3 秒重连前，前端需先确保获取到最新有效（或静默续签后）的 `accessToken` 再发起重连；服务端检测到 `tokenVersion` 变更时主动关闭受影响会话。
4. **Docker 环境无字体库与离线部署兼容**：`deploy/Dockerfile.backend` 使用 `eclipse-temurin:17-jre-alpine` 无系统字体环境，因此后端仅生成标准 `otpauth://totp/...` URI，二维码图片由前端 `qrcode` 库在浏览器本地 Canvas/DataURL 渲染，既规避服务端 AWT 异常，又不向任何外部接口泄露 TOTP 密钥。
5. **跨标签页会话同步**：监听浏览器的 `storage` 事件，若一个标签页主动退出登录或续签了新 Token，其他同源标签页同步更新状态或退回登录页。

---

## 文件改动清单总览

### 后端新增与修改 (`bit-mq-backend`)
- **Create**: `src/main/resources/db/migration/V15__add_sys_user_auth.sql`
- **Create**: `src/main/java/com/bitmq/domain/entity/SysUser.java`
- **Create**: `src/main/java/com/bitmq/mapper/SysUserMapper.java`
- **Create**: `src/main/java/com/bitmq/common/security/JwtTokenProvider.java`
- **Create**: `src/main/java/com/bitmq/common/security/TotpUtil.java`
- **Create**: `src/main/java/com/bitmq/config/security/JwtAuthenticationFilter.java`
- **Create**: `src/main/java/com/bitmq/config/security/RestAuthenticationEntryPoint.java`
- **Create**: `src/main/java/com/bitmq/config/security/WebSocketAuthInterceptor.java`
- **Create**: `src/main/java/com/bitmq/service/AuthService.java`
- **Create**: `src/main/java/com/bitmq/controller/AppAuthController.java`
- **Create**: `src/main/java/com/bitmq/domain/dto/auth/` 目录下请求与响应 DTO（10 个文件）
- **Modify**: `src/main/java/com/bitmq/common/response/ResultCode.java`（补充认证/2FA 相关错误码）
- **Modify**: `src/main/java/com/bitmq/config/SecurityConfig.java`（启用 JWT 鉴权链与白名单）
- **Modify**: `src/main/java/com/bitmq/config/WebSocketConfig.java`（挂载 `WebSocketAuthInterceptor`）
- **Modify**: `src/main/java/com/bitmq/websocket/QuantTelemetryWebSocketHandler.java`（会话属性记录与失效断开清理）
- **Modify**: `src/main/resources/application.yml`（补充 `bitmq.security.auth` JWT/Token/2FA 配置项）

### 前端新增与修改 (`bit-mq-web`)
- **Modify**: `package.json`（引入 `qrcode` 与 `@types/qrcode`）
- **Create**: `src/lib/modules/auth/models/auth.types.ts`
- **Create**: `src/lib/auth/tokenStorage.ts`
- **Modify**: `src/lib/axios/axios.ts`（注入 Bearer Token、单飞锁静默自动续签、`401` 拦截与无感重试）
- **Modify**: `src/lib/axios/NetWorkController.ts`（新增 `/api/auth/*` 全套接口方法）
- **Create**: `src/components/auth/AuthProvider.tsx`（全局认证状态、后台定时续签、跨标签页同步与路由守卫 `AuthGate`）
- **Modify**: `src/app/layout.tsx`（挂载 `AuthProvider`）
- **Create**: `src/app/setup/page.tsx` + `src/components/auth/SetupAccountForm.tsx`
- **Create**: `src/app/login/page.tsx` + `src/components/auth/LoginForm.tsx`
- **Create**: `src/components/dashboard/AccountSecurityTab.tsx`（修改用户名密码、2FA 扫码绑定/解绑）
- **Modify**: `src/components/dashboard/SystemSettingsModal.tsx`（新增第 3 个页签「账户安全与 2FA」）
- **Modify**: `src/components/dashboard/OverviewHeader.tsx`（展示当前管理员用户名与「退出登录」按钮）
- **Modify**: `src/hooks/useQuantTelemetry.ts`（等待认证就绪后再建连 WebSocket，重连前自动获取最新有效 Token）

---

## 详细实施任务拆解

### Task 1: 数据库迁移与系统用户实体、错误码扩展

**Files:**
- Create: `bit-mq-backend/src/main/resources/db/migration/V15__add_sys_user_auth.sql`
- Create: `bit-mq-backend/src/main/java/com/bitmq/domain/entity/SysUser.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/mapper/SysUserMapper.java`
- Modify: `bit-mq-backend/src/main/java/com/bitmq/common/response/ResultCode.java`
- Modify: `bit-mq-backend/src/main/resources/application.yml`

**Step 1: 编写 Flyway 迁移脚本 `V15__add_sys_user_auth.sql`**
```sql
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
```

**Step 2: 创建 `SysUser.java` 与 `SysUserMapper.java`**
- `SysUser` 使用 `@TableName("t_sys_user")`、`@TableId(type = IdType.AUTO)`、`@Data`，字段与表结构一一对应，全部标注 `@Schema`。
- `SysUserMapper extends BaseMapper<SysUser>`。

**Step 3: 扩展 `ResultCode.java` 与 `application.yml`**
- `ResultCode` 增加：
  - `AUTH_ALREADY_INITIALIZED(4001, "系统管理员已初始化，禁止重复设置")`
  - `AUTH_INVALID_CREDENTIALS(4002, "用户名或密码错误")`
  - `AUTH_TOO_MANY_ATTEMPTS(4003, "失败次数过多，请稍后再试")`
  - `AUTH_2FA_INVALID(4004, "动态验证码错误或已过期")`
  - `AUTH_TOKEN_EXPIRED(401, "登录状态已过期，请重新登录")`
- `application.yml` 增加 `bitmq.security.auth`：
  - `jwt-secret: ${BITMQ_JWT_SECRET:}`（为空时自动基于 `bitmq.security.aes-master-key` SHA-256 派生 256-bit HMAC 密钥）
  - `access-token-ttl-seconds: 7200`
  - `refresh-token-ttl-seconds: 604800`
  - `totp-issuer: BitQuant`

---

### Task 2: JWT 签发校验器、TOTP 工具类与 DTO 定义

**Files:**
- Create: `bit-mq-backend/src/main/java/com/bitmq/common/security/JwtTokenProvider.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/common/security/TotpUtil.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/domain/dto/auth/AuthStatusResponseDto.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/domain/dto/auth/AuthSetupParamDto.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/domain/dto/auth/AuthLoginParamDto.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/domain/dto/auth/Auth2FaVerifyParamDto.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/domain/dto/auth/AuthRefreshParamDto.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/domain/dto/auth/AuthLogoutParamDto.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/domain/dto/auth/AuthLoginResponseDto.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/domain/dto/auth/AuthTokenResponseDto.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/domain/dto/auth/AuthProfileResponseDto.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/domain/dto/auth/UpdatePasswordParamDto.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/domain/dto/auth/TotpSetupResponseDto.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/domain/dto/auth/Auth2FaCodeParamDto.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/domain/dto/auth/Auth2FaDisableParamDto.java`

**Step 1: 实现 `JwtTokenProvider`**
- 使用 `io.jsonwebtoken:jjwt-api:0.12.3`（`Jwts.builder()` / `Jwts.parser()`）和 `Keys.hmacShaKeyFor(...)`。
- 提供方法：
  - `String generateAccessToken(SysUser user)`
  - `String generateRefreshToken(SysUser user, String jti)`
  - `JwtClaims parseAndValidate(String token, String expectedTokenType)`（返回包含 `userId`, `username`, `tokenVersion`, `jti`, `tokenType`, `expiresAt` 的不可变值对象；若签名非法/过期/类型不符抛出 `BusinessException(401, ...)`）。

**Step 2: 实现 `TotpUtil`（RFC 6238）**
- `generateSecret()`：使用 `SecureRandom` 生成 20 字节随机数，通过 `cn.hutool.core.codec.Base32.encode(...)` 输出标准 Base32 密钥。
- `buildOtpAuthUri(String issuer, String username, String base32Secret)`：生成标准 `otpauth://totp/{issuer}:{username}?secret={secret}&issuer={issuer}&algorithm=SHA1&digits=6&period=30`。
- `verifyCode(String base32Secret, String code)`：校验 6 位纯数字格式，以 30 秒为时间步长，检查 `[-1, 0, +1]` 窗口（容忍 ±30 秒时钟偏差），采用常量时间比对（`MessageDigest.isEqual`）防时序侧信道。

**Step 3: 编写 Auth 请求与响应 DTO**
- 所有 DTO 均标注 `@Schema`，请求 DTO 使用 `jakarta.validation.constraints.*`（如 `@NotBlank`、`@Size`、`@Pattern`）进行严格格式校验：
  - 用户名规则：`^[a-zA-Z0-9_.-]{3,32}$`
  - 密码长度：`8 ~ 64` 字符
  - 2FA 验证码：`^\d{6}$`

---

### Task 3: 认证核心服务 `AuthService` 与控制器 `AppAuthController`

**Files:**
- Create: `bit-mq-backend/src/main/java/com/bitmq/service/AuthService.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/controller/AppAuthController.java`

**Step 1: 实现 `AuthService` 核心方法**
- `PasswordEncoder`：使用 `BCryptPasswordEncoder`（由 `SecurityConfig` 暴露为 Bean）。
- `StringRedisTemplate` 管理状态：
  - `getAuthStatus(Long currentUserId)`：查询 `t_sys_user` 是否已初始化；仅当 `currentUserId != null` 时回填 `username`、`totpEnabled`，匿名查询仅返回 `initialized`。
  - `setupInitialUser(AuthSetupParamDto param)`：校验 `selectCount == 0`（利用唯一约束与事务防并发双写），创建用户、`BCrypt` 加密密码、`tokenVersion = 1`，签发双 Token 并写入 Redis Refresh Key 与 `tokenVersion` 缓存。
  - `login(AuthLoginParamDto param, String clientIp)`：检查 IP 失败锁定；校验用户名与密码；若未启用 2FA 则签发双 Token；若已启用 2FA 则生成 `challengeId` 写入 Redis（TTL 5 分钟），返回 `requires2fa = true` 与 `tempToken`。
  - `verifyLogin2Fa(Auth2FaVerifyParamDto param)`：从 Redis 取出挑战数据，校验重试次数（上限 5 次），解密 `totp_secret` 校验 6 位码，通过后删除挑战 Key 并签发双 Token。
  - `refreshTokens(AuthRefreshParamDto param)`：解析校验 `REFRESH` JWT -> 校验 Redis `bitmq:auth:refresh:{uid}:{jti}` 存在 -> 校验 `tokenVersion` 与库中一致 -> 删除旧 `jti` Key -> 签发全新 Access Token（2h）与全新 Refresh Token（7d，重新写入 Redis TTL 7d）。
  - `logout(Long userId, AuthLogoutParamDto param)`：若传入 `refreshToken` 则精准删除对应 `jti` Key；若用户要求全端下线则递增 `tokenVersion` 并清理全部会话 Key。
  - `updatePasswordAndUsername(Long userId, UpdatePasswordParamDto param)`：校验当前密码；若用户已开启 2FA，则强制校验 `param.getTotpCode()`；校验通过后更新密码哈希（及可选新用户名）、递增 `tokenVersion`、刷新 Redis `bitmq:auth:tv:{uid}`、删除所有历史 Refresh Token，并签发一套新双 Token 返回给当前前端保持登录态。
  - `initiateTotpSetup(Long userId, String currentPassword)`：校验当前密码（确认本人操作），生成新 TOTP Secret 并 AES 加密暂存 Redis `bitmq:auth:2fa:setup:{uid}`（TTL 10 分钟），返回明文 `secret` 与 `otpauthUri`。
  - `confirmAndEnableTotp(Long userId, String code)`：从 Redis 读取待绑定密钥，解密并验证 6 位动态码，通过后持久化至 `t_sys_user.totp_secret`、`totp_enabled = 1` 并删除临时 Redis Key。
  - `disableTotp(Long userId, Auth2FaDisableParamDto param)`：校验当前密码 + 当前 6 位 2FA 动态码，通过后清空 `totp_secret` 并置 `totp_enabled = 0`。

**Step 2: 编写 `AppAuthController`**
- `GET /api/auth/status`
- `POST /api/auth/setup`
- `POST /api/auth/login`
- `POST /api/auth/login/2fa`
- `POST /api/auth/refresh`
- `POST /api/auth/logout`
- `GET /api/auth/profile`
- `POST /api/auth/password/update`
- `POST /api/auth/2fa/setup`
- `POST /api/auth/2fa/enable`
- `POST /api/auth/2fa/disable`
- 严格遵循无路径参数、POST 全 `@RequestBody`、无 `Map` 返回规范。

---

### Task 4: Spring Security JWT 过滤器、401 入口与 WebSocket 握手鉴权

**Files:**
- Create: `bit-mq-backend/src/main/java/com/bitmq/config/security/JwtAuthenticationFilter.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/config/security/RestAuthenticationEntryPoint.java`
- Create: `bit-mq-backend/src/main/java/com/bitmq/config/security/WebSocketAuthInterceptor.java`
- Modify: `bit-mq-backend/src/main/java/com/bitmq/config/SecurityConfig.java`
- Modify: `bit-mq-backend/src/main/java/com/bitmq/config/WebSocketConfig.java`
- Modify: `bit-mq-backend/src/main/java/com/bitmq/websocket/QuantTelemetryWebSocketHandler.java`

**Step 1: 实现 `JwtAuthenticationFilter` 与 `RestAuthenticationEntryPoint`**
- `JwtAuthenticationFilter`（继承 `OncePerRequestFilter`）：
  - 提取 `Authorization: Bearer <token>`。
  - 解析验证 Access Token，并比对 Redis（缺失时回源 MySQL 并回填 Redis）中的 `tokenVersion`。
  - 校验通过后构建 `UsernamePasswordAuthenticationToken(AuthPrincipal(userId, username), null, Collections.emptyList())` 写入 `SecurityContextHolder`。
  - 校验失败时清理上下文，交由 `RestAuthenticationEntryPoint` 返回 HTTP Status `401` 与 JSON `Result.fail(401, "登录状态已过期，请重新登录")`。

**Step 2: 更新 `SecurityConfig.java`**
- 注册 `BCryptPasswordEncoder` Bean。
- 保留 OpenAPI / Swagger `.denyAll()`。
- 放行白名单：
  - `/api/auth/status`, `/api/auth/setup`, `/api/auth/login`, `/api/auth/login/2fa`, `/api/auth/refresh`
  - `/actuator/health`
  - `/ws/**`（在 HTTP 层先放行升级握手，具体鉴权由 `WebSocketAuthInterceptor` 在 `beforeHandshake` 阶段完成并拒绝未授权连接）
- 其余 `/api/**` 与 `/actuator/**` 均设为 `.authenticated()`。
- 挂载 `JwtAuthenticationFilter` 于 `UsernamePasswordAuthenticationFilter` 之前，配置 `exceptionHandling(e -> e.authenticationEntryPoint(restAuthenticationEntryPoint))`。

**Step 3: 实现 `WebSocketAuthInterceptor` 并更新 `WebSocketConfig` / `QuantTelemetryWebSocketHandler`**
- `WebSocketAuthInterceptor.beforeHandshake`：从请求 Query 参数解析 `token`，校验 Access Token 与 `tokenVersion`；无效则设置响应状态 `401 UNAUTHORIZED` 并返回 `false` 阻断建连；有效则写入 `attributes.put("userId", ...)` 和 `attributes.put("tokenVersion", ...)`。
- `QuantTelemetryWebSocketHandler`：在发送广播或定时检测时，若发现某会话对应的最新 `tokenVersion` 已变更（如用户改密或强制下线），主动关闭该 `WebSocketSession`（`CloseStatus(4001, "Session invalidated")`）。

---

### Task 5: 前端依赖、Auth 模型、Token 持久化与自动续签拦截器

**Files:**
- Modify: `bit-mq-web/package.json`（新增 `qrcode`, `@types/qrcode`）
- Create: `bit-mq-web/src/lib/modules/auth/models/auth.types.ts`
- Create: `bit-mq-web/src/lib/auth/tokenStorage.ts`
- Modify: `bit-mq-web/src/lib/axios/axios.ts`
- Modify: `bit-mq-web/src/lib/axios/NetWorkController.ts`

**Step 1: 安装依赖与定义模型**
- 在 `bit-mq-web` 中安装 `qrcode` 与 `@types/qrcode`。
- 创建 `auth.types.ts` 定义与后端 DTO 对齐的 TypeScript 接口：`AuthStatusResponse`、`AuthLoginResponse`、`AuthTokenResponse`、`AuthProfileResponse`、`TotpSetupResponse` 等。

**Step 2: 实现 `tokenStorage.ts`**
- 使用 `localStorage` key `bitmq_auth_session` 存取 `{ accessToken, refreshToken, accessExpiresAt, refreshExpiresAt, username, totpEnabled }`。
- 提供工具方法：
  - `getAuthSession()` / `setAuthSession(...)` / `clearAuthSession()`
  - `isAccessTokenExpiringSoon(bufferMs = 15 * 60 * 1000)`
  - `hasValidRefreshToken()`
  - `ensureValidAccessToken()`：实现**全局单飞锁（`refreshInFlightPromise`）**。若 Access Token 仍充裕直接返回；若临近过期或已过期且 Refresh Token 有效，则发起一次裸 `axios.post('/api/auth/refresh', { refreshToken })`（绕过业务拦截器防死循环）更新本地双 Token；若失败则清空会话并派发全局登出事件 `bitmq:auth-expired`。

**Step 3: 升级 `axios.ts` 与 `NetWorkController.ts`**
- `axios.ts` 请求拦截器：
  - 白名单接口（`/api/auth/status`, `/api/auth/setup`, `/api/auth/login`, `/api/auth/login/2fa`, `/api/auth/refresh`）直接透传（`/api/auth/status` 若本地有有效 Token 则附带 `Authorization`，否则不强行刷新）。
  - 其他业务请求先执行 `await ensureValidAccessToken()`，自动挂载 `Authorization: Bearer ${token}`。
- `axios.ts` 响应拦截器：
  - 同时识别 HTTP `401` 与业务体 `response.data?.code === 401`。
  - 若业务请求遇到 `401` 且未重试过（`_retry`），强制调用 `refreshSessionForce()` 换发新 Token 并重放原请求；若刷新仍失败则清理会话触发 `bitmq:auth-expired` 跳转 `/login`。
- `NetWorkController.ts` 补充认证与 2FA 相关全部静态方法。

---

### Task 6: 前端全局认证守卫 `AuthProvider`、初始化页 `/setup` 与登录页 `/login`

**Files:**
- Create: `bit-mq-web/src/components/auth/AuthProvider.tsx`
- Modify: `bit-mq-web/src/app/layout.tsx`
- Create: `bit-mq-web/src/components/auth/SetupAccountForm.tsx`
- Create: `bit-mq-web/src/app/setup/page.tsx`
- Create: `bit-mq-web/src/components/auth/LoginForm.tsx`
- Create: `bit-mq-web/src/app/login/page.tsx`

**Step 1: 实现 `AuthProvider` 与路由守卫**
- 维护全局状态：`initialized`、`isAuthenticated`、`isChecking`、`user`（`username`, `totpEnabled`），以及 `refreshAuthState()`、`logout()` 方法。
- 初始化检查逻辑（每次路由切换或首次挂载）：
  1. 若本地存在过期/临近过期的 Access Token 且 Refresh Token 有效，先静默调用 `ensureValidAccessToken()` 完成无感续签；
  2. 调用 `GET /api/auth/status`；
  3. 若 `!initialized` 且当前不在 `/setup` -> `router.replace('/setup')`；
  4. 若 `initialized && !authenticated` 且当前不在 `/login` -> `router.replace('/login')`；
  5. 若 `initialized && authenticated` 且当前在 `/login` 或 `/setup` -> `router.replace('/')`。
- **后台静默续签定时器**：已登录状态下每 5 分钟检查一次 `isAccessTokenExpiringSoon(15 * 60 * 1000)`，并监听 `visibilitychange`（切回标签页立即检查续签）和 `storage`（跨标签页同步登出/续签）。
- 未完成鉴权检查前在受保护页面显示暗色量化终端加载态遮罩，彻底避免未登录闪现仪表盘数据。

**Step 2: 实现 `/setup` 页面 (`SetupAccountForm`)**
- 视觉风格与主面板 `#0b0e11` + `#1e2329` + 金融金/绿保持一致。
- 表单字段：管理员用户名（3~32 位字母数字下划线点短横线）、登录密码（不少于 8 位，含可见性切换与强度提示）、确认密码（实时一致性校验）。
- 提交后调用 `POST /api/auth/setup`，成功后保存双 Token，更新 `AuthProvider` 状态并跳转 `/`。

**Step 3: 实现 `/login` 页面 (`LoginForm`)**
- 两阶段交互：
  - **阶段一（账号密码）**：用户名 + 密码输入，展示「7 天活跃滑动自动续签」安全提示。提交调用 `POST /api/auth/login`。
  - **阶段二（2FA 动态校验，仅当 `requires2fa === true` 时切换显示）**：展示 6 位数字验证码输入界面（支持粘贴 6 位数字自动填充、键盘回车提交），调用 `POST /api/auth/login/2fa`，并提供「返回重新输入账号密码」按钮。
- 登录成功后持久化双 Token 并跳转到原目标页面或 `/`。

---

### Task 7: 系统设置「账户安全与 2FA」页签、顶部登出与 WebSocket 鉴权联动

**Files:**
- Create: `bit-mq-web/src/components/dashboard/AccountSecurityTab.tsx`
- Modify: `bit-mq-web/src/components/dashboard/SystemSettingsModal.tsx`
- Modify: `bit-mq-web/src/components/dashboard/OverviewHeader.tsx`
- Modify: `bit-mq-web/src/hooks/useQuantTelemetry.ts`

**Step 1: 实现 `AccountSecurityTab.tsx`**
- 进入页签时调用 `GET /api/auth/profile` 拉取最新账户资料（用户名、2FA 开启状态、最后登录时间）。
- **区块 A：登录凭证修改（修改用户名 / 修改密码）**
  - 字段：当前密码（必填）、新用户名（默认回显当前用户名，可修改）、新密码（至少 8 位）、确认新密码；若当前已开启 2FA，动态展示「2FA 动态验证码」必填输入框。
  - 提交调用 `POST /api/auth/password/update`，后端使所有历史设备 Token 失效并签发新 Token，前端更新本地会话并弹窗提示成功。
- **区块 B：2FA 双重认证管理 (TOTP)**
  - 未开启状态：点击「开启 2FA 认证」-> 输入当前密码验证身份 -> 调用 `POST /api/auth/2fa/setup` -> 使用 `qrcode.toDataURL(otpauthUri)` 本地渲染二维码图片 + 展示可复制的 Base32 密钥（支持 Google Authenticator / Microsoft Authenticator / 1Password）-> 输入 App 生成的 6 位动态码 -> 调用 `POST /api/auth/2fa/enable` 完成绑定。
  - 已开启状态：展示绿色「已开启 TOTP 保护」状态徽章；提供「关闭 2FA」折叠区域，需输入当前密码 + 6 位动态码调用 `POST /api/auth/2fa/disable` 解除绑定。

**Step 2: 集成至 `SystemSettingsModal.tsx`**
- 在顶部标签栏增加第 3 个页签 `账户安全与 2FA`（`activeTab: 'EXCHANGE' | 'LLM' | 'SECURITY'`），渲染 `<AccountSecurityTab />`。

**Step 3: 更新 `OverviewHeader.tsx`**
- 右侧动作区展示当前登录管理员用户名标签及「退出登录」按钮，点击通过 `useModal().confirm(...)` 二次确认后调用 `AuthProvider.logout()`（服务端吊销 Refresh Token + 清理本地缓存 + 跳转 `/login`）。

**Step 4: 更新 `useQuantTelemetry.ts`**
- 从 `useAuth()` 读取 `isAuthenticated` 状态：仅当 `isAuthenticated === true` 时才拉取初始接口与建立 WebSocket 连接。
- 建立 WebSocket 前调用 `await ensureValidAccessToken()` 获取最新有效 Token，连接地址拼装为 `${baseWsUrl}?token=${encodeURIComponent(token)}`；当 WebSocket 断开重连时同样先刷新/获取有效 Token 再重连；当退出登录时立即关闭 WebSocket 且停止重连定时器。

---

### Task 8: 静态编译与构建校验

**Step 1: 后端编译校验**
```bash
cd bit-mq-backend && ./gradlew compileJava
```
预期：Build Successful，无编译错误或注解处理异常。

**Step 2: 前端类型与生产构建校验**
```bash
cd bit-mq-web && npx tsc --noEmit && npm run build
```
预期：TypeScript 零报错，`next build` 成功生成 Standalone 产物。

**Step 3: 人工联调与验收清单（由用户在本地启动服务后验证）**
1. 清空或全新数据库启动后访问 `http://localhost:3300`，自动重定向至 `/setup`，尝试直接请求业务接口（如 `/api/strategy/status`）返回 `401`。
2. 完成用户名、密码初始化后自动进入系统主面板，验证 `localStorage` 已存储双 Token，WebSocket 实时遥测正常在线。
3. 刷新浏览器或关闭重开标签页，无需登录直接进入主面板；模拟删除或篡改 `accessToken` 保留有效 `refreshToken`，刷新页面可静默续签并正常访问；同时删除或使 `refreshToken` 过期后自动跳转 `/login`。
4. 在「系统设置 -> 账户安全与 2FA」修改密码后，旧 Token 被吊销，当前端无缝保持登录或用新密码可正常登录。
5. 在「账户安全与 2FA」扫码开启 2FA 后退出登录，再次登录输入正确账号密码时拦截并弹出 2FA 验证码步骤，输错拒绝、输对放行；关闭 2FA 后恢复仅账号密码登录。
