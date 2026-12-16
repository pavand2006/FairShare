package com.fairshare.security;

import com.fairshare.service.LoginNotificationService;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.authentication.SimpleUrlAuthenticationSuccessHandler;
import org.springframework.stereotype.Component;

@Component
public class PasswordAuthenticationSuccessHandler extends SimpleUrlAuthenticationSuccessHandler {

    private final LoginNotificationService loginNotificationService;

    public PasswordAuthenticationSuccessHandler(LoginNotificationService loginNotificationService) {
        this.loginNotificationService = loginNotificationService;
        setDefaultTargetUrl("/dashboard");
        setAlwaysUseDefaultTargetUrl(true);
    }

    @Override
    public void onAuthenticationSuccess(
            HttpServletRequest request,
            HttpServletResponse response,
            Authentication authentication) throws IOException, ServletException {
        loginNotificationService.notifyLoginAsync(authentication, "Password", request);
        super.onAuthenticationSuccess(request, response, authentication);
    }
}
