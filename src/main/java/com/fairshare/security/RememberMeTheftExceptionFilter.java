package com.fairshare.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.web.authentication.RememberMeServices;
import org.springframework.security.web.authentication.rememberme.CookieTheftException;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Handles {@link CookieTheftException} from remember-me auto-login gracefully by clearing the
 * cookie, security context, and session and redirecting to {@code /login?rememberMeInvalid}
 * instead of surfacing an unhandled HTTP 500.
 */
public class RememberMeTheftExceptionFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RememberMeTheftExceptionFilter.class);

    private final RememberMeServices rememberMeServices;
    private final SessionRegistry sessionRegistry;

    public RememberMeTheftExceptionFilter(
            RememberMeServices rememberMeServices,
            SessionRegistry sessionRegistry) {
        this.rememberMeServices = rememberMeServices;
        this.sessionRegistry = sessionRegistry;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        try {
            filterChain.doFilter(request, response);
        } catch (CookieTheftException ex) {
            log.warn("Remember-me token mismatch detected; invalidated user persistent tokens and redirected to login.");
            if (rememberMeServices instanceof FairShareRememberMeServices fairShareRememberMe) {
                fairShareRememberMe.cancelRememberMeCookie(request, response);
            }
            HttpSession session = request.getSession(false);
            if (session != null) {
                try {
                    sessionRegistry.removeSessionInformation(session.getId());
                    session.invalidate();
                } catch (IllegalStateException ignored) {
                    // Session was already invalidated concurrently.
                }
            }
            SecurityContextHolder.clearContext();
            if (!response.isCommitted()) {
                response.setHeader("Cache-Control", "no-store");
                response.sendRedirect("/login?rememberMeInvalid");
            }
        }
    }
}
