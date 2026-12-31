package com.ticketflow.gateway;

import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

@Component
@Order(-20)
class RequestAudit implements WebFilter {
    private static final Logger AUDIT = LoggerFactory.getLogger(RequestAudit.class);
    private static final String HEADER = "X-Request-Id";
    private static final Pattern PRIVILEGED = Pattern.compile(
            "/api/(?:v1/admin/events|customers)(?:/[0-9]{1,19})?(?:/(?:summary|manager|publish|unpublish|close|archive))?"
            + "|/api/v1/(?:support/(?:health|bookings/[0-9]{1,19})|me/profile/closure-request)");
    private static final Pattern CREATED_EVENT = Pattern.compile("/api/v1/admin/events/[0-9]{1,19}");

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String id = UUID.randomUUID().toString();
        String path = exchange.getRequest().getPath().value();
        var request = exchange.getRequest().mutate().headers(headers -> headers.set(HEADER, id)).build();
        var downstream = exchange.mutate().request(request).build();
        exchange.getResponse().getHeaders().set(HEADER, id);
        boolean legacyEventWrite = (path.equals("/api/events") || path.equals("/api/v1/events"))
                && request.getMethod() == org.springframework.http.HttpMethod.POST;
        if (!PRIVILEGED.matcher(path).matches() && !legacyEventWrite) {
            return chain.filter(downstream);
        }
        return exchange.getPrincipal().ofType(JwtAuthenticationToken.class)
                .map(identity -> identity.getToken().getSubject())
                .defaultIfEmpty("anonymous")
                .flatMap(subject -> {
                    String actor = subject.matches("[A-Za-z0-9_:-]{1,255}") ? subject : "authenticated";
                    exchange.getResponse().beforeCommit(() -> {
                        var status = exchange.getResponse().getStatusCode();
                        var location = exchange.getResponse().getHeaders().getLocation();
                        String target = location != null && CREATED_EVENT.matcher(location.getPath()).matches()
                                ? location.getPath() : path;
                        AUDIT.info("privileged requestId={} actor={} method={} resource={} status={} target={}",
                                id, actor, request.getMethod().name(), path, status == null ? 200 : status.value(), target);
                        return Mono.empty();
                    });
                    return chain.filter(downstream);
                });
    }
}
