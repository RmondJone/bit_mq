package com.bitmq.domain.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "交易所连通性测试与账户信息查询入参")
public class CheckExchangeConfigParamDto {

    @NotBlank(message = "交易所类型不能为空")
    @Schema(description = "交易所标识: BINANCE, OKX, BYBIT", example = "BINANCE")
    private String exchangeType;

    @Schema(description = "待测试的 API Key (若为空或含掩码***则读取后端数据库已保存的 Key)")
    private String apiKey;

    @Schema(description = "待测试的 Secret Key (若为空或含掩码***则读取后端数据库已保存的 Secret)")
    private String secretKey;

    @Schema(description = "待测试的 Passphrase (OKX 专用，若为空或含掩码***则读取后端数据库已保存的 Passphrase)")
    private String passphrase;

    @Schema(description = "是否使用测试网: 0-主网, 1-测试网 (若为空则读取后端配置)", example = "0")
    private Integer isTestnet;
}
