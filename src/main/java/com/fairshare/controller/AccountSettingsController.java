package com.fairshare.controller;

import com.fairshare.model.ExternalIdentity;
import com.fairshare.model.User;
import com.fairshare.repository.UserRepository;
import com.fairshare.security.FairShareOidcUserService;
import com.fairshare.security.FairShareUserDetails;
import com.fairshare.service.ExternalAuthService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Locale;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
public class AccountSettingsController {

    private final UserRepository userRepository;
    private final ExternalAuthService externalAuthService;
    private final PasswordEncoder passwordEncoder;
    private final ObjectProvider<ClientRegistrationRepository> clientRegistrationRepositoryProvider;

    public AccountSettingsController(
            UserRepository userRepository,
            ExternalAuthService externalAuthService,
            PasswordEncoder passwordEncoder,
            ObjectProvider<ClientRegistrationRepository> clientRegistrationRepositoryProvider) {
        this.userRepository = userRepository;
        this.externalAuthService = externalAuthService;
        this.passwordEncoder = passwordEncoder;
        this.clientRegistrationRepositoryProvider = clientRegistrationRepositoryProvider;
    }

    @GetMapping("/settings")
    public String settings(@AuthenticationPrincipal FairShareUserDetails userDetails, Model model) {
        User user = userRepository.findById(userDetails.getId())
                .orElseThrow(() -> new IllegalArgumentException("User not found."));
        Optional<ExternalIdentity> googleIdentity = externalAuthService.findGoogleIdentity(user.getId());

        String name = user.getName();
        String initial = (name != null && !name.isBlank())
                ? name.substring(0, 1).toUpperCase(Locale.ROOT)
                : "U";

        model.addAttribute("activePage", "settings");
        model.addAttribute("userName", name);
        model.addAttribute("userInitial", initial);
        model.addAttribute("userEmail", user.getEmail());
        model.addAttribute("hasPassword", user.hasPassword());
        model.addAttribute("googleOAuthEnabled", isGoogleOAuthEnabled());
        model.addAttribute("googleLinked", googleIdentity.isPresent());
        model.addAttribute("googleEmail", googleIdentity.map(ExternalIdentity::getProviderEmail).orElse(null));
        return "settings";
    }

    @PostMapping("/account/google/link/start")
    public String startGoogleLink(
            @AuthenticationPrincipal FairShareUserDetails userDetails,
            @RequestParam(value = "currentPassword", required = false) String currentPassword,
            HttpServletRequest request,
            RedirectAttributes redirectAttributes) {

        if (!isGoogleOAuthEnabled()) {
            redirectAttributes.addFlashAttribute("errorMessage", "Google sign-in is not configured.");
            return "redirect:/settings";
        }

        User user = userRepository.findById(userDetails.getId())
                .orElseThrow(() -> new IllegalArgumentException("User not found."));

        if (user.hasPassword()) {
            if (currentPassword == null || !passwordEncoder.matches(currentPassword, user.getPasswordHash())) {
                redirectAttributes.addFlashAttribute("errorMessage",
                        "Current password is incorrect. Confirm your password to link Google.");
                return "redirect:/settings";
            }
        }

        request.getSession(true).setAttribute(
                FairShareOidcUserService.SESSION_GOOGLE_LINK_USER_ID,
                userDetails.getId());
        return "redirect:/oauth2/authorization/google";
    }

    @PostMapping("/account/google/unlink")
    public String unlinkGoogle(
            @AuthenticationPrincipal FairShareUserDetails userDetails,
            RedirectAttributes redirectAttributes) {
        try {
            externalAuthService.unlinkGoogleAccount(userDetails.getId());
            redirectAttributes.addFlashAttribute("successMessage", "Google account unlinked.");
        } catch (IllegalStateException ex) {
            redirectAttributes.addFlashAttribute("errorMessage", ex.getMessage());
        }
        return "redirect:/settings";
    }

    private boolean isGoogleOAuthEnabled() {
        return clientRegistrationRepositoryProvider.getIfAvailable() != null;
    }
}
