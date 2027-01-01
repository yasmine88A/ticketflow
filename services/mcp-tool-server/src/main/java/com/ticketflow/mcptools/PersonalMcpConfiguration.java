package com.ticketflow.mcptools;

import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpStatelessSyncServer;
import io.modelcontextprotocol.server.transport.HttpServletStatelessServerTransport;
import io.modelcontextprotocol.spec.McpSchema.ServerCapabilities;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Map;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;

@Configuration
@ConditionalOnProperty(name = "ticketflow.mcp.personal-enabled", havingValue = "true")
class PersonalMcpConfiguration {
    private static final String PATH = "/mcp/personal";
    private static final String OWNER = "verifiedOwner";

    @Bean
    HttpServletStatelessServerTransport personalTransport() {
        return HttpServletStatelessServerTransport.builder().messageEndpoint(PATH).maxRequestSize(8192)
                .contextExtractor(request -> McpTransportContext.create(Map.of(OWNER, request.getAttribute(OWNER))))
                .build();
    }

    @Bean
    ServletRegistrationBean<HttpServletStatelessServerTransport> personalServlet(
            @Qualifier("personalTransport") HttpServletStatelessServerTransport transport) {
        return new ServletRegistrationBean<>(transport, PATH);
    }

    @Bean(destroyMethod = "close")
    McpStatelessSyncServer personalMcpServer(@Qualifier("personalTransport") HttpServletStatelessServerTransport transport,
                                           PersonalTools tools) {
        return McpServer.sync(transport)
                .serverInfo("ticketflow-personal-bookings", "1.0")
                .capabilities(ServerCapabilities.builder().tools(false).build()).requestTimeout(Duration.ofSeconds(4))
                .toolCall(CatalogueTools.tool(PersonalTools.LIST, "Lire les réservations du compte lié.", """
                        {"type":"object","properties":{},"additionalProperties":false}
                        """), (context, request) -> tools.list((String) context.get(OWNER), request.arguments()))
                .toolCall(CatalogueTools.tool(PersonalTools.DETAIL, "Lire le statut d’une réservation du compte lié.", """
                        {"type":"object","required":["id"],"additionalProperties":false,
                         "properties":{"id":{"type":"integer","minimum":1,"maximum":9223372036854775807}}}
                        """), (context, request) -> tools.detail((String) context.get(OWNER), request.arguments()))
                .build();
    }

    @Bean
    FilterRegistrationBean<Filter> personalAuthorization(@Value("${TICKETFLOW_MCPPERSONAL_TOKEN:}") String token,
            @Value("${TICKETFLOW_MCP_TOKEN:}") String publicToken) {
        if (token.length() < 32 || token.equals(publicToken)) {
            throw new IllegalStateException("Une identité MCP personnelle distincte est requise.");
        }
        byte[] expected = ("Bearer " + token).getBytes(StandardCharsets.UTF_8);
        var registration = new FilterRegistrationBean<Filter>((request, response, chain) -> {
            var http = (HttpServletRequest) request;
            var out = (HttpServletResponse) response;
            if (http.getHeader(HttpHeaders.ORIGIN) != null) {
                out.setStatus(HttpServletResponse.SC_FORBIDDEN);
                return;
            }
            String authorization = http.getHeader(HttpHeaders.AUTHORIZATION);
            String owner = http.getHeader(PersonalTools.OWNER_HEADER);
            if (authorization == null || !MessageDigest.isEqual(expected, authorization.getBytes(StandardCharsets.UTF_8))
                    || owner == null || !owner.matches("[A-Za-z0-9_.:-]{1,255}")) {
                out.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                return;
            }
            request.setAttribute(OWNER, owner);
            chain.doFilter(request, response);
        });
        registration.addUrlPatterns(PATH);
        return registration;
    }
}
