package com.mealhub.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import io.swagger.v3.oas.models.servers.Server;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI mealHubOpenAPI() {
        Server server = new Server();
        server.setUrl("http://localhost:8080");
        server.setDescription("本地开发环境");

        Contact contact = new Contact();
        contact.setName("MealHub 团队");
        contact.setEmail("support@mealhub.com");
        contact.setUrl("https://mealhub.com");

        License mitLicense = new License().name("MIT License").url("https://opensource.org/licenses/MIT");

        Info info = new Info()
                .title("MealHub 秒杀系统 API")
                .version("1.0.0")
                .contact(contact)
                .description("这是一个高性能秒杀系统的 REST API 文档。系统实现了分布式锁、二级缓存、限流保护、异步订单等核心功能。")
                .termsOfService("https://mealhub.com/terms")
                .license(mitLicense);

        return new OpenAPI()
                .info(info)
                .servers(List.of(server));
    }
}