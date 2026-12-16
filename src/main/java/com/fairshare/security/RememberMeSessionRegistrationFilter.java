package com.fairshare.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import org.springframework.security.authentication.RememberMeAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Registers sessions established via remember-me auto-login into {@link SessionRegistry}
 * so password resets and session revocation expire them alongside form/OAuth sessions.
 */
public class RememberMeSessionRegistrationFilter extends OncePerRequestFilter {

    private final SessionRegistry sessionRegistry;

    public RememberMeSessionRegistrationFilter(SessionRegistry sessionRegistry) {
        this.sessionRegistry = sessionRegistry;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {

        registerIfRememberMe(request);
        filterChain.doFilter(request, response);
        registerIfRememberMe(request);
    }

    private void registerIfRememberMe(HttpServletRequest request) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (!(auth instanceof RememberMeAuthenticationToken) || !auth.isAuthenticated()) {
            return;
        }
        HttpSession session = request.getSession(false);
        if (session == null) {
            return;
        }
        try {
            String sessionId = session.getId();
            if (sessionRegistry.getSessionInformation(sessionId) == null) {
                sessionRegistry.registerNewSession(sessionId, auth.getPrincipal());
            }
        } catch (IllegalStateException ignored) {
            // Session was invalidated concurrently during request processing.
        }
    }
}
