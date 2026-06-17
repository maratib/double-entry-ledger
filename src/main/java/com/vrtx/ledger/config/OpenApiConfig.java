package com.vrtx.ledger.config;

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
        public OpenAPI customOpenAPI() {
                return new OpenAPI()
                                .info(new Info()
                                                .title("VRTX Ledger Service API")
                                                .version("1.0.0")
                                                .description("Interactive API documentation for the VRTX Ledger Service. "
                                                                +
                                                                "This service provides secure, audit-compliant transactional ledger endpoints.")
                                                .contact(new Contact()
                                                                .name("VRTX Developer Platform Support")
                                                                .email("support@vrtx.com")))
                                .servers(List.of(
                                                new Server().url("http://localhost:8080")
                                                                .description("Local Development Server")));
        }
}
