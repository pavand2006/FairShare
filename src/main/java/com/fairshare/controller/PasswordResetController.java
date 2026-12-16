package com.fairshare.controller;

import com.fairshare.dto.ForgotPasswordRequest;
import com.fairshare.dto.ResetPasswordRequest;
import com.fairshare.security.PasswordResetRateLimiter;
import com.fairshare.service.InvalidPasswordException;
import com.fairshare.service.InvalidPasswordResetTokenException;
import com.fairshare.service.PasswordResetRequestResult;
import com.fairshare.service.PasswordResetService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

@Controller
public class PasswordResetController {

    private static final String RESET_RATE_LIMIT_MESSAGE =
            "Too many password reset attempts. Please try again later.";

    private final PasswordResetService passwordResetService;
    private final PasswordResetRateLimiter rateLimiter;

    public PasswordResetController(
            PasswordResetService passwordResetService,
            PasswordResetRateLimiter rateLimiter) {
        this.passwordResetService = passwordResetService;
        this.rateLimiter = rateLimiter;
    }

    @GetMapping("/forgot-password")
    public String forgotPasswordForm(Model model) {
        if (!model.containsAttribute("forgotPasswordRequest")) {
            model.addAttribute("forgotPasswordRequest", new ForgotPasswordRequest());
        }
        return "forgot-password";
    }

    @PostMapping("/forgot-password")
    public String requestReset(
            @Valid @ModelAttribute("forgotPasswordRequest") ForgotPasswordRequest forgotPasswordRequest,
            BindingResult bindingResult,
            HttpServletRequest request,
            HttpServletResponse response,
            Model model) {

        if (bindingResult.hasErrors()) {
            return "forgot-password";
        }

        String clientIp = PasswordResetRateLimiter.resolveClientIp(request);
        PasswordResetRequestResult result =
                passwordResetService.requestPasswordReset(forgotPasswordRequest.getEmail(), clientIp);

        if (result.status() == PasswordResetRequestResult.Status.RATE_LIMITED) {
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            model.addAttribute("rateLimitError", result.message());
            return "forgot-password";
        }

        return "redirect:/forgot-password/sent";
    }

    @GetMapping("/forgot-password/sent")
    public String forgotPasswordSent(Model model) {
        model.addAttribute("confirmationMessage", PasswordResetRequestResult.GENERIC_ACCEPTED_MESSAGE);
        return "forgot-password-sent";
    }

    @GetMapping("/reset-password")
    public String resetPasswordForm(
            @RequestParam(value = "token", required = false) String token,
            Model model) {
        boolean tokenValid = passwordResetService.isTokenValid(token);
        model.addAttribute("tokenValid", tokenValid);

        if (tokenValid && !model.containsAttribute("resetPasswordRequest")) {
            ResetPasswordRequest form = new ResetPasswordRequest();
            form.setToken(token);
            model.addAttribute("resetPasswordRequest", form);
        }
        return "reset-password";
    }

    @PostMapping("/reset-password")
    public String submitPasswordReset(
            @Valid @ModelAttribute("resetPasswordRequest") ResetPasswordRequest resetPasswordRequest,
            BindingResult bindingResult,
            HttpServletRequest request,
            HttpServletResponse response,
            Model model) {

        String clientIp = PasswordResetRateLimiter.resolveClientIp(request);
        if (!rateLimiter.allowResetSubmission(clientIp)) {
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            model.addAttribute("tokenValid", true);
            model.addAttribute("rateLimitError", RESET_RATE_LIMIT_MESSAGE);
            clearSubmittedPasswords(resetPasswordRequest);
            return "reset-password";
        }

        String rawToken = resetPasswordRequest.getToken();
        if (!passwordResetService.isTokenValid(rawToken)) {
            model.addAttribute("tokenValid", false);
            clearSubmittedPasswords(resetPasswordRequest);
            return "reset-password";
        }

        if (!bindingResult.hasFieldErrors("newPassword")
                && !bindingResult.hasFieldErrors("confirmPassword")
                && !Objects.equals(resetPasswordRequest.getNewPassword(), resetPasswordRequest.getConfirmPassword())) {
            bindingResult.rejectValue("confirmPassword", "mismatch", "Passwords do not match.");
        }

        if (bindingResult.hasErrors()) {
            model.addAttribute("tokenValid", true);
            clearSubmittedPasswords(resetPasswordRequest);
            return "reset-password";
        }

        try {
            passwordResetService.resetPassword(rawToken, resetPasswordRequest.getNewPassword());
        } catch (InvalidPasswordResetTokenException ex) {
            model.addAttribute("tokenValid", false);
            clearSubmittedPasswords(resetPasswordRequest);
            return "reset-password";
        } catch (InvalidPasswordException ex) {
            bindingResult.rejectValue("newPassword", "invalid", ex.getMessage());
            model.addAttribute("tokenValid", true);
            clearSubmittedPasswords(resetPasswordRequest);
            return "reset-password";
        }

        return "redirect:/login?reset";
    }

    private static void clearSubmittedPasswords(ResetPasswordRequest form) {
        if (form != null) {
            form.setNewPassword(null);
            form.setConfirmPassword(null);
        }
    }
}
