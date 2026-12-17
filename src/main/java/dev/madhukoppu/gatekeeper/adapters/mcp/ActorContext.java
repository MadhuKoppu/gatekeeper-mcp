package dev.madhukoppu.gatekeeper.adapters.mcp;

import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpTransportContextExtractor;
import java.security.Principal;
import java.util.Map;
import org.springframework.ai.mcp.annotation.context.McpModernRequestContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.function.ServerRequest;

/**
 * Carries the authenticated caller from Spring Security into tool calls. The MODERN transport starts with an
 * empty context; this extractor puts the principal name (the API key's name) in, never a raw header.
 */
@Configuration
public class ActorContext {

    static final String ACTOR = "gatekeeper.actor";

    @Bean
    McpTransportContextExtractor<ServerRequest> actorExtractor() {
        return request -> McpTransportContext.create(Map.of(ACTOR,
                request.principal().map(Principal::getName).orElse("anonymous")));
    }

    static String actor(McpModernRequestContext ctx) {
        Object a = ctx == null || ctx.transportContext() == null ? null : ctx.transportContext().get(ACTOR);
        return a == null ? "anonymous" : "agent:" + a;
    }
}
