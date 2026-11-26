package com.bitmq.config.security;

import com.bitmq.common.exception.BusinessException;
import com.bitmq.common.security.AuthPrincipal;
import com.bitmq.common.security.AuthSessionStore;
import com.bitmq.common.security.JwtTokenProvider;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Collections;
import java.util.Objects;

@Slf4j
@Component
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    public static final String ATTR_AUTH_ERROR = "BITMQ_AUTH_ERROR";
    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtTokenProvider jwtTokenProvider;
    private final AuthSessionStore authSessionStore;

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String authHeader = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (authHeader != null && authHeader.startsWith(BEARER_PREFIX)) {
            String token = authHeader.substring(BEARER_PREFIX.length()).trim();
            if (!token.isEmpty()) {
                try {
                    JwtTokenProvider.JwtClaims claims = jwtTokenProvider.parseAndValidate(
                            token,
                            JwtTokenProvider.TOKEN_TYPE_ACCESS
                    );
                    Integer currentVersion = authSessionStore.getEffectiveTokenVersion(claims.getUserId());
                    if (currentVersion == null || !Objects.equals(currentVersion, claims.getTokenVersion())) {
                        request.setAttribute(ATTR_AUTH_ERROR, "登录凭证已失效，请重新登录");
                        SecurityContextHolder.clearContext();
                    } else {
                        AuthPrincipal principal = new AuthPrincipal(
                                claims.getUserId(),
                                claims.getUsername(),
                                claims.getTokenVersion()
                        );
                        UsernamePasswordAuthenticationToken authentication =
                                new UsernamePasswordAuthenticationToken(principal, null, Collections.emptyList());
                        SecurityContextHolder.getContext().setAuthentication(authentication);
                    }
                } catch (BusinessException ex) {
                    request.setAttribute(ATTR_AUTH_ERROR, ex.getMessage());
                    SecurityContextHolder.clearContext();
                } catch (Exception ex) {
                    log.debug("JWT 过滤器鉴权异常: {}", ex.getMessage());
                    request.setAttribute(ATTR_AUTH_ERROR, "认证令牌无效");
                    SecurityContextHolder.clearContext();
                }
            }
        }
        filterChain.doFilter(request, response);
    }
}
