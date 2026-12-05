package com.arcana.cloud.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/**
 * Authenticates {@code /internal/**} requests by the shared service token.
 * Fails closed: if no token is configured (e.g. monolithic mode), every
 * internal request is rejected with 401.
 */
public class InternalServiceTokenFilter extends OncePerRequestFilter {

    public static final String INTERNAL_PREFIX = "/internal/";
    public static final String ROLE = "INTERNAL_SERVICE";

    private final ObjectProvider<InternalServiceToken> tokenProvider;

    public InternalServiceTokenFilter(ObjectProvider<InternalServiceToken> tokenProvider) {
        this.tokenProvider = tokenProvider;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return !path.startsWith(INTERNAL_PREFIX);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        InternalServiceToken token = tokenProvider.getIfAvailable();
        if (token == null || !token.matches(request.getHeader(InternalServiceToken.HEADER))) {
            SecurityContextHolder.clearContext();
            // setStatus (not sendError): sendError forwards to /error, which the
            // security chain then answers with 403 instead of 401.
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType("application/json");
            response.getWriter().write("{\"success\":false,\"message\":\"Unauthorized\"}");
            return;
        }
        var auth = new UsernamePasswordAuthenticationToken(
            "internal-service", null, List.of(new SimpleGrantedAuthority("ROLE_" + ROLE)));
        SecurityContextHolder.getContext().setAuthentication(auth);
        chain.doFilter(request, response);
    }
}
