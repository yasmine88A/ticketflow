package com.ticketflow.mcptools;

import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpStatelessSyncServer;
import io.modelcontextprotocol.server.transport.HttpServletStatelessServerTransport;
import io.modelcontextprotocol.spec.McpSchema.ServerCapabilities;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;

@Configuration
class McpConfiguration {
    private static final String MCP_PATH = "/mcp";

    @Bean(destroyMethod = "close")
    McpStatelessSyncServer mcpServer(@Qualifier("mcpTransport") HttpServletStatelessServerTransport transport, CatalogueTools tools) {
        return McpServer.sync(transport)
                .serverInfo("ticketflow-public-catalogue", "1.0")
                .capabilities(ServerCapabilities.builder().tools(false).build())
                .requestTimeout(Duration.ofSeconds(4))
                .toolCall(tools.searchTool(), (context, request) -> tools.search(request.arguments()))
                .toolCall(tools.detailTool(), (context, request) -> tools.detail(request.arguments()))
                .build();
    }

    @Bean
    HttpServletStatelessServerTransport mcpTransport() {
        return HttpServletStatelessServerTransport.builder()
                .messageEndpoint(MCP_PATH)
                .maxRequestSize(8192)
                .build();
    }

    @Bean
    ServletRegistrationBean<HttpServletStatelessServerTransport> mcpServlet(
            @Qualifier("mcpTransport") HttpServletStatelessServerTransport transport) {
        return new ServletRegistrationBean<>(transport, MCP_PATH);
    }

    @Bean
    FilterRegistrationBean<jakarta.servlet.Filter> mcpAuthorization(@Value("${TICKETFLOW_MCP_TOKEN:}") String token) {
        if (token.length() < 32) {
            throw new IllegalStateException("Identité interne MCP requise.");
        }
        byte[] expected = ("Bearer " + token).getBytes(StandardCharsets.UTF_8);
        var registration = new FilterRegistrationBean<jakarta.servlet.Filter>((request, response, chain) -> {
            var httpRequest = (jakarta.servlet.http.HttpServletRequest) request;
            var httpResponse = (HttpServletResponse) response;
            if (httpRequest.getHeader(HttpHeaders.ORIGIN) != null) {
                httpResponse.setStatus(HttpServletResponse.SC_FORBIDDEN);
                return;
            }
            String authorization = httpRequest.getHeader(HttpHeaders.AUTHORIZATION);
            if (authorization == null || !MessageDigest.isEqual(expected, authorization.getBytes(StandardCharsets.UTF_8))) {
                httpResponse.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
                httpResponse.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                return;
            }
            chain.doFilter(request, response);
        });
        registration.addUrlPatterns(MCP_PATH);
        return registration;
    }
}
