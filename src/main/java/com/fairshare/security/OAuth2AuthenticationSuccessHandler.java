package com.fairshare.security;

import com.fairshare.repository.UserRepository;
import com.fairshare.service.LoginNotificationService;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.util.Optional;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.security.web.authentication.RememberMeServices;
import org.springframework.stereotype.Component;

@Component
public class OAuth2AuthenticationSuccessHandler implements AuthenticationSuccessHandler {

    private final RememberMeServices rememberMeServices;
    private final LoginNotificationService loginNotificationService;
    private final UserRepository userRepository;
    private final SessionRegistry sessionRegistry;

    public OAuth2AuthenticationSuccessHandler(
            RememberMeServices rememberMeServices,
            LoginNotificationService loginNotificationService,
            UserRepository userRepository,
            SessionRegistry sessionRegistry) {
        this.rememberMeServices = rememberMeServices;
        this.loginNotificationService = loginNotificationService;
        this.userRepository = userRepository;
        this.sessionRegistry = sessionRegistry;
    }

    @Override
    public void onAuthenticationSuccess(
            HttpServletRequest request,
            HttpServletResponse response,
            Authentication authentication) throws IOException, ServletException {

        HttpSession session = request.getSession(false);
        boolean linkCompleted = false;
        boolean rememberMeRequested = false;

        if (session != null) {
            Object linkFlag = session.getAttribute(FairShareOidcUserService.SESSION_GOOGLE_LINK_COMPLETED);
            session.removeAttribute(FairShareOidcUserService.SESSION_GOOGLE_LINK_COMPLETED);
            linkCompleted = Boolean.TRUE.equals(linkFlag);

            Object rememberFlag = session.getAttribute(FairShareOidcUserService.SESSION_GOOGLE_REMEMBER_ME);
            session.removeAttribute(FairShareOidcUserService.SESSION_GOOGLE_REMEMBER_ME);
            rememberMeRequested = Boolean.TRUE.equals(rememberFlag);
        }

        if (isStaleSession(authentication)) {
            SessionVersionValidationFilter.rejectStaleSession(
                    request, response, sessionRegistry, rememberMeServices);
            return;
        }

        if (linkCompleted) {
            response.sendRedirect("/settings?linked=true");
            return;
        }

        if (rememberMeRequested) {
            HttpServletRequest wrappedRequest = new HttpServletRequestWrapper(request) {
                @Override
                public String getParameter(String name) {
                    if ("remember-me".equals(name)) {
                        return "true";
                    }
                    return super.getParameter(name);
                }
            };
            if (rememberMeServices instanceof FairShareRememberMeServices fairShareRememberMe) {
                if (!fairShareRememberMe.issueTokenIfCurrent(wrappedRequest, response, authentication)) {
                    SessionVersionValidationFilter.rejectStaleSession(
                            request, response, sessionRegistry, rememberMeServices);
                    return;
                }
            } else {
                rememberMeServices.loginSuccess(wrappedRequest, response, authentication);
            }
        }

        loginNotificationService.notifyLoginAsync(authentication, "Google", request);
        response.sendRedirect("/dashboard");
    }

    private boolean isStaleSession(Authentication authentication) {
        if (authentication == null
                || !(authentication.getPrincipal() instanceof FairShareUserDetails userDetails)
                || userDetails.getId() == null) {
            return false;
        }
        Optional<Long> currentVersion = userRepository.findSessionVersionById(userDetails.getId());
        return currentVersion.isEmpty() || currentVersion.get() != userDetails.getSessionVersion();
    }
}
