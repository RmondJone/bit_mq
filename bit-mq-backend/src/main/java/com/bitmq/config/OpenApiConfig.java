package com.bitmq.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI customOpenAPI() {
        return new OpenAPI()
                .info(new Info()
                        .title("BitQuant Brain - 比特币合约智能量化交易系统 API")
                        .version("1.0.0")
                        .description("提供主流交易所(币安/OKX/Bybit)对接、阶梯移动止盈、硬止损、大模型量化大脑决策、高保真模拟仓与实时遥测接口")
                        .contact(new Contact().name("BitQuant Dev Team"))
                        .license(new License().name("Apache 2.0")));
    }
}
