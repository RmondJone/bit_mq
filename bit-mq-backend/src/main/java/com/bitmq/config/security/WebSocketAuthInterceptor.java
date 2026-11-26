package com.bitmq.config.security;

import com.bitmq.common.security.AuthSessionStore;
import com.bitmq.common.security.JwtTokenProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.Map;
import java.util.Objects;

/**
 * WebSocket 握手阶段 JWT 鉴权拦截器
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WebSocketAuthInterceptor implements HandshakeInterceptor {

    public static final String WS_ATTR_USER_ID = "wsUserId";
    public static final String WS_ATTR_TOKEN_VERSION = "wsTokenVersion";

    private final JwtTokenProvider jwtTokenProvider;
    private final AuthSessionStore authSessionStore;

    @Override
    public boolean beforeHandshake(
            ServerHttpRequest request,
            ServerHttpResponse response,
            WebSocketHandler wsHandler,
            Map<String, Object> attributes
    ) {
        try {
            String token = UriComponentsBuilder.fromUri(request.getURI())
                    .build()
                    .getQueryParams()
                    .getFirst("token");
            if (token == null || token.isBlank()) {
                response.setStatusCode(HttpStatus.UNAUTHORIZED);
                return false;
            }

            JwtTokenProvider.JwtClaims claims = jwtTokenProvider.parseAndValidate(
                    token.trim(),
                    JwtTokenProvider.TOKEN_TYPE_ACCESS
            );
            Integer currentVersion = authSessionStore.getEffectiveTokenVersion(claims.getUserId());
            if (currentVersion == null || !Objects.equals(currentVersion, claims.getTokenVersion())) {
                response.setStatusCode(HttpStatus.UNAUTHORIZED);
                return false;
            }

            attributes.put(WS_ATTR_USER_ID, claims.getUserId());
            attributes.put(WS_ATTR_TOKEN_VERSION, claims.getTokenVersion());
            return true;
        } catch (Exception e) {
            log.debug("WebSocket 握手鉴权失败: {}", e.getMessage());
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }
    }

    @Override
    public void afterHandshake(
            ServerHttpRequest request,
            ServerHttpResponse response,
            WebSocketHandler wsHandler,
            Exception exception
    ) {
        // no-op
    }
}
