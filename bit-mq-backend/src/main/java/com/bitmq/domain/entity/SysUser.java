package com.bitmq.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

@Data
@TableName("t_sys_user")
@Schema(description = "系统管理员用户实体")
public class SysUser implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    @Schema(description = "主键ID")
    private Long id;

    @Schema(description = "管理员用户名")
    private String username;

    @Schema(description = "BCrypt 密码哈希")
    private String passwordHash;

    @Schema(description = "2FA TOTP 密钥 (AES-256-GCM 加密)")
    private String totpSecret;

    @Schema(description = "是否启用 2FA: 0-未启用, 1-已启用")
    private Integer totpEnabled;

    @Schema(description = "令牌版本号 (改密或全局登出时递增)")
    private Integer tokenVersion;

    @Schema(description = "最后登录时间")
    private LocalDateTime lastLoginTime;

    @Schema(description = "创建时间")
    private LocalDateTime createTime;

    @Schema(description = "更新时间")
    private LocalDateTime updateTime;
}
