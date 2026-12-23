package com.agentx.platform.server.security;

import com.agentx.platform.core.auth.EmbedTokenService;
import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.error.PlatformException;
import org.springframework.stereotype.Component;

@Component
public class RequestAuthentication {

    private static final String BEARER_PREFIX = "Bearer ";

    private final EmbedTokenService tokens;

    public RequestAuthentication(EmbedTokenService tokens) {
        this.tokens = tokens;
    }

    public Principal requirePrincipal(String authorizationHeader) {
        if (authorizationHeader == null || !authorizationHeader.startsWith(BEARER_PREFIX)) {
            throw PlatformException.unauthenticated("Missing or malformed bearer credential");
        }
        String token = authorizationHeader.substring(BEARER_PREFIX.length()).trim();
        return tokens.verify(token);
    }
}
