package com.fairshare.controller;

import com.fairshare.dto.RegistrationRequest;
import com.fairshare.security.FairShareOidcUserService;
import com.fairshare.service.DuplicateEmailException;
import com.fairshare.service.InvalidPasswordException;
import com.fairshare.service.UserService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
public class AuthController {

    private final UserService userService;
    private final ObjectProvider<ClientRegistrationRepository> clientRegistrationRepositoryProvider;

    public AuthController(
            UserService userService,
            ObjectProvider<ClientRegistrationRepository> clientRegistrationRepositoryProvider) {
        this.userService = userService;
        this.clientRegistrationRepositoryProvider = clientRegistrationRepositoryProvider;
    }

    @GetMapping("/login")
    public String loginForm(Model model, Authentication authentication) {
        if (isAuthenticated(authentication)) {
            return "redirect:/dashboard";
        }
        model.addAttribute("googleOAuthEnabled", isGoogleOAuthEnabled());
        return "login";
    }

    @GetMapping("/register")
    public String registerForm(Model model, Authentication authentication) {
        if (isAuthenticated(authentication)) {
            return "redirect:/dashboard";
        }
        if (!model.containsAttribute("registrationRequest")) {
            model.addAttribute("registrationRequest", new RegistrationRequest());
        }
        model.addAttribute("googleOAuthEnabled", isGoogleOAuthEnabled());
        return "register";
    }

    @PostMapping("/register")
    public String register(
            @Valid @ModelAttribute("registrationRequest") RegistrationRequest registrationRequest,
            BindingResult bindingResult,
            Model model,
            RedirectAttributes redirectAttributes) {

        if (bindingResult.hasErrors()) {
            model.addAttribute("googleOAuthEnabled", isGoogleOAuthEnabled());
            return "register";
        }

        try {
            userService.register(registrationRequest);
        } catch (DuplicateEmailException ex) {
            bindingResult.rejectValue("email", "duplicate", ex.getMessage());
            model.addAttribute("googleOAuthEnabled", isGoogleOAuthEnabled());
            return "register";
        } catch (InvalidPasswordException ex) {
            bindingResult.rejectValue("password", "invalid", ex.getMessage());
            model.addAttribute("googleOAuthEnabled", isGoogleOAuthEnabled());
            return "register";
        }

        redirectAttributes.addFlashAttribute("registered", true);
        return "redirect:/login";
    }

    @PostMapping("/oauth2/google")
    public String startGoogleLogin(
            @RequestParam(value = "rememberMe", required = false) Boolean rememberMe,
            HttpServletRequest request) {
        if (!isGoogleOAuthEnabled()) {
            return "redirect:/login?oauthError=disabled";
        }
        request.getSession(true).setAttribute(
                FairShareOidcUserService.SESSION_GOOGLE_REMEMBER_ME,
                Boolean.TRUE.equals(rememberMe));
        return "redirect:/oauth2/authorization/google";
    }

    private boolean isGoogleOAuthEnabled() {
        return clientRegistrationRepositoryProvider.getIfAvailable() != null;
    }

    private boolean isAuthenticated(Authentication authentication) {
        return authentication != null
                && authentication.isAuthenticated()
                && !(authentication instanceof AnonymousAuthenticationToken);
    }
}
