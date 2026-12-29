package com.ticketflow.mcptools;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.openfeign.EnableFeignClients;

@SpringBootApplication
@EnableFeignClients
public class McpToolApplication {
    public static void main(String[] args) {
        SpringApplication.run(McpToolApplication.class, args);
    }
}
