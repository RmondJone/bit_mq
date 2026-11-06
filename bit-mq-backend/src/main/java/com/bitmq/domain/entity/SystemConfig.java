package com.bitmq.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

@Data
@TableName("t_system_config")
@Schema(description = "系统运行时动态配置实体")
public class SystemConfig implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    @Schema(description = "主键ID")
    private Long id;

    @Schema(description = "配置分组")
    private String configGroup;

    @Schema(description = "配置项键名")
    private String configKey;

    @Schema(description = "配置项值")
    private String configValue;

    @Schema(description = "是否加密存储: 0-明文, 1-密文")
    private Integer isEncrypted;

    @Schema(description = "配置说明")
    private String description;

    @Schema(description = "创建时间")
    private LocalDateTime createTime;

    @Schema(description = "更新时间")
    private LocalDateTime updateTime;
}
