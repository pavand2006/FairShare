package com.fairshare.security;

import com.fairshare.service.LoginNotificationService;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.security.web.authentication.RememberMeServices;
import org.springframework.stereotype.Component;

@Component
public class OAuth2AuthenticationSuccessHandler implements AuthenticationSuccessHandler {

    private final RememberMeServices rememberMeServices;
    private final LoginNotificationService loginNotificationService;

    public OAuth2AuthenticationSuccessHandler(
            RememberMeServices rememberMeServices,
            LoginNotificationService loginNotificationService) {
        this.rememberMeServices = rememberMeServices;
        this.loginNotificationService = loginNotificationService;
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
            rememberMeServices.loginSuccess(wrappedRequest, response, authentication);
        }

        loginNotificationService.notifyLoginAsync(authentication, "Google", request);
        response.sendRedirect("/dashboard");
    }
}
