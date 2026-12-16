package com.fairshare.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.stereotype.Component;

@Component
public class OAuth2AuthenticationFailureHandler implements AuthenticationFailureHandler {

    @Override
    public void onAuthenticationFailure(
            HttpServletRequest request,
            HttpServletResponse response,
            AuthenticationException exception) throws IOException {

        HttpSession session = request.getSession(false);
        if (session != null) {
            session.removeAttribute(FairShareOidcUserService.SESSION_GOOGLE_LINK_USER_ID);
            session.removeAttribute(FairShareOidcUserService.SESSION_GOOGLE_LINK_COMPLETED);
            session.removeAttribute(FairShareOidcUserService.SESSION_GOOGLE_REMEMBER_ME);
        }

        if (exception instanceof OAuth2AuthenticationException oauthEx) {
            String code = oauthEx.getError().getErrorCode();
            switch (code) {
                case "account_exists_unlinked" -> {
                    response.sendRedirect("/login?oauthError=account_exists");
                    return;
                }
                case "unverified_email" -> {
                    response.sendRedirect("/login?oauthError=unverified_email");
                    return;
                }
                case "google_already_linked" -> {
                    response.sendRedirect("/settings?oauthError=already_linked");
                    return;
                }
                case "link_session_invalid" -> {
                    response.sendRedirect("/login?oauthError=link_expired");
                    return;
                }
                default -> {
                    response.sendRedirect("/login?oauthError=failed");
                    return;
                }
            }
        }

        response.sendRedirect("/login?oauthError=failed");
    }
}
