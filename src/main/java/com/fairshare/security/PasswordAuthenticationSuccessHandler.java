package com.fairshare.security;

import com.fairshare.model.User;
import com.fairshare.repository.UserRepository;
import com.fairshare.service.LoginNotificationService;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Objects;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.web.authentication.RememberMeServices;
import org.springframework.security.web.authentication.SimpleUrlAuthenticationSuccessHandler;
import org.springframework.stereotype.Component;

@Component
public class PasswordAuthenticationSuccessHandler extends SimpleUrlAuthenticationSuccessHandler {

    private final LoginNotificationService loginNotificationService;
    private final UserRepository userRepository;
    private final RememberMeServices rememberMeServices;
    private final SessionRegistry sessionRegistry;

    public PasswordAuthenticationSuccessHandler(
            LoginNotificationService loginNotificationService,
            UserRepository userRepository,
            RememberMeServices rememberMeServices,
            SessionRegistry sessionRegistry) {
        this.loginNotificationService = loginNotificationService;
        this.userRepository = userRepository;
        this.rememberMeServices = rememberMeServices;
        this.sessionRegistry = sessionRegistry;
        setDefaultTargetUrl("/dashboard");
        setAlwaysUseDefaultTargetUrl(true);
    }

    @Override
    public void onAuthenticationSuccess(
            HttpServletRequest request,
            HttpServletResponse response,
            Authentication authentication) throws IOException, ServletException {
        if (authentication != null && authentication.getPrincipal() instanceof FairShareUserDetails userDetails
                && userDetails.getId() != null) {
            User current = userRepository.findById(userDetails.getId()).orElse(null);
            if (current == null
                    || current.getSessionVersion() != userDetails.getSessionVersion()
                    || !Objects.equals(current.getPasswordHash(), userDetails.getPassword())) {
                // FairShareRememberMeServices already prevented issuing a new persistent token when stale;
                // cancel only this client's cookie so concurrent post-reset logins on other devices survive.
                SessionVersionValidationFilter.rejectStaleSession(
                        request, response, sessionRegistry, rememberMeServices);
                return;
            }
        }
        loginNotificationService.notifyLoginAsync(authentication, "Password", request);
        super.onAuthenticationSuccess(request, response, authentication);
    }
}
