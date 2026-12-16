package com.fairshare.security;

import com.fairshare.repository.UserRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.util.Optional;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.web.authentication.RememberMeServices;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Validates the authenticated principal's persisted {@code sessionVersion} against the database
 * so stale sessions created before or during a password reset race are immediately rejected
 * across password, Google OAuth, and remember-me authentication paths.
 */
public class SessionVersionValidationFilter extends OncePerRequestFilter {

    private final UserRepository userRepository;
    private final SessionRegistry sessionRegistry;
    private final RememberMeServices rememberMeServices;

    public SessionVersionValidationFilter(
            UserRepository userRepository,
            SessionRegistry sessionRegistry,
            RememberMeServices rememberMeServices) {
        this.userRepository = userRepository;
        this.sessionRegistry = sessionRegistry;
        this.rememberMeServices = rememberMeServices;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return "/login".equals(path)
                || "/logout".equals(path)
                || "/register".equals(path)
                || "/health".equals(path)
                || "/favicon.svg".equals(path)
                || path.startsWith("/css/")
                || path.startsWith("/js/");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {

        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null
                && authentication.isAuthenticated()
                && authentication.getPrincipal() instanceof FairShareUserDetails userDetails
                && userDetails.getId() != null) {
            Optional<Long> currentVersion = userRepository.findSessionVersionById(userDetails.getId());
            if (currentVersion.isEmpty() || currentVersion.get() != userDetails.getSessionVersion()) {
                rejectStaleSession(request, response, sessionRegistry, rememberMeServices);
                return;
            }
        }

        filterChain.doFilter(request, response);
    }

    static void rejectStaleSession(
            HttpServletRequest request,
            HttpServletResponse response,
            SessionRegistry sessionRegistry,
            RememberMeServices rememberMeServices) throws IOException {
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
        response.sendRedirect("/login?expired");
    }
}
