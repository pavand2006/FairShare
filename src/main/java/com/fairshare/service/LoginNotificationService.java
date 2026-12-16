package com.fairshare.service;

import com.fairshare.security.FairShareUserDetails;
import jakarta.servlet.http.HttpServletRequest;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;

@Service
public class LoginNotificationService {

    public static final String SUBJECT = "New sign-in to your FairShare account";

    private static final Logger log = LoggerFactory.getLogger(LoginNotificationService.class);
    private static final DateTimeFormatter TIMESTAMP_FORMATTER =
            DateTimeFormatter.ofPattern("dd MMM yyyy, HH:mm:ss 'UTC'");

    private final EmailService emailService;
    private final Executor loginNotificationExecutor;

    public LoginNotificationService(
            EmailService emailService,
            @Qualifier("loginNotificationExecutor") Executor loginNotificationExecutor) {
        this.emailService = emailService;
        this.loginNotificationExecutor = loginNotificationExecutor;
    }

    public void notifyLoginAsync(Authentication authentication, String authMethod, HttpServletRequest request) {
        if (authentication == null || !(authentication.getPrincipal() instanceof FairShareUserDetails userDetails)) {
            return;
        }
        if (!emailService.isEnabled()) {
            return;
        }

        String recipientEmail = userDetails.getEmail();
        if (recipientEmail == null || recipientEmail.isBlank()) {
            return;
        }

        String recipientName = (userDetails.getName() != null && !userDetails.getName().isBlank())
                ? userDetails.getName().trim()
                : "there";
        String method = (authMethod != null && !authMethod.isBlank()) ? authMethod : "Unknown";
        String timestamp = TIMESTAMP_FORMATTER.format(ZonedDateTime.now(ZoneOffset.UTC));
        UserAgentInfo ua = parseUserAgent(request != null ? request.getHeader("User-Agent") : null);

        LoginNotificationEvent event = new LoginNotificationEvent(
                recipientEmail,
                recipientName,
                method,
                timestamp,
                ua.browser(),
                ua.operatingSystem());

        try {
            loginNotificationExecutor.execute(() -> sendSafely(event));
        } catch (RejectedExecutionException ex) {
            log.warn("Login notification dropped due to executor saturation for {}",
                    NoOpEmailService.maskRecipient(event.recipientEmail()));
        } catch (RuntimeException ex) {
            log.warn("Unable to schedule login notification for {} ({})",
                    NoOpEmailService.maskRecipient(event.recipientEmail()),
                    ex.getClass().getSimpleName());
        }
    }

    private void sendSafely(LoginNotificationEvent event) {
        try {
            EmailMessage message = new EmailMessage(
                    event.recipientEmail(),
                    event.recipientName(),
                    SUBJECT,
                    renderHtml(event),
                    renderText(event));
            EmailSendResult result = emailService.send(message);
            if (!result.isSent() && result.status() == EmailSendResult.Status.FAILED) {
                log.warn("Login notification delivery failed for {}: {}",
                        NoOpEmailService.maskRecipient(event.recipientEmail()),
                        result.errorReason());
            }
        } catch (Exception ex) {
            log.warn("Unexpected error sending login notification for {} ({})",
                    NoOpEmailService.maskRecipient(event.recipientEmail()),
                    ex.getClass().getSimpleName());
        }
    }

    static UserAgentInfo parseUserAgent(String userAgent) {
        if (userAgent == null || userAgent.isBlank()) {
            return new UserAgentInfo("Unknown", "Unknown");
        }

        String browser = "Unknown";
        if (userAgent.contains("Edg/") || userAgent.contains("Edge/")) {
            browser = "Microsoft Edge";
        } else if (userAgent.contains("OPR/") || userAgent.contains("Opera")) {
            browser = "Opera";
        } else if (userAgent.contains("Firefox/")) {
            browser = "Mozilla Firefox";
        } else if (userAgent.contains("Chrome/") || userAgent.contains("CriOS/")) {
            browser = "Google Chrome";
        } else if (userAgent.contains("Safari/")) {
            browser = "Safari";
        }

        String os = "Unknown";
        if (userAgent.contains("iPhone") || userAgent.contains("iPad") || userAgent.contains("iOS")) {
            os = "iOS";
        } else if (userAgent.contains("Android")) {
            os = "Android";
        } else if (userAgent.contains("Windows")) {
            os = "Windows";
        } else if (userAgent.contains("Mac OS X") || userAgent.contains("Macintosh")) {
            os = "macOS";
        } else if (userAgent.contains("Linux")) {
            os = "Linux";
        }

        return new UserAgentInfo(browser, os);
    }

    private String renderHtml(LoginNotificationEvent event) {
        String safeName = HtmlUtils.htmlEscape(event.recipientName());
        String safeMethod = HtmlUtils.htmlEscape(event.authMethod());
        String safeTime = HtmlUtils.htmlEscape(event.formattedTimestamp());
        String safeBrowser = HtmlUtils.htmlEscape(event.browser());
        String safeOs = HtmlUtils.htmlEscape(event.operatingSystem());

        return """
                <!DOCTYPE html>
                <html lang="en">
                <body style="margin:0;padding:24px;background-color:#F8FAF9;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,sans-serif;color:#17221E;">
                  <table role="presentation" width="100%%" cellspacing="0" cellpadding="0" style="max-width:560px;margin:0 auto;background-color:#FFFFFF;border:1px solid #D9E6DF;border-radius:12px;overflow:hidden;">
                    <tr>
                      <td style="background-color:#123D30;padding:20px 24px;color:#FFFFFF;">
                        <div style="font-size:18px;font-weight:700;letter-spacing:-0.01em;">FairShare</div>
                        <div style="font-size:13px;color:#E7F2EC;margin-top:4px;">Security Notification</div>
                      </td>
                    </tr>
                    <tr>
                      <td style="padding:24px;">
                        <h1 style="margin:0 0 12px;font-size:20px;color:#123D30;">New sign-in to your FairShare account</h1>
                        <p style="margin:0 0 16px;font-size:15px;line-height:1.5;">Hi %s,</p>
                        <p style="margin:0 0 16px;font-size:15px;line-height:1.5;">We noticed a new sign-in to your FairShare account with the details below:</p>
                        <table role="presentation" width="100%%" cellspacing="0" cellpadding="0" style="background-color:#E7F2EC;border-radius:8px;padding:14px 16px;margin-bottom:18px;font-size:14px;">
                          <tr><td style="padding:4px 0;color:#123D30;font-weight:600;width:140px;">Method</td><td style="padding:4px 0;">%s</td></tr>
                          <tr><td style="padding:4px 0;color:#123D30;font-weight:600;">Time</td><td style="padding:4px 0;">%s</td></tr>
                          <tr><td style="padding:4px 0;color:#123D30;font-weight:600;">Browser</td><td style="padding:4px 0;">%s</td></tr>
                          <tr><td style="padding:4px 0;color:#123D30;font-weight:600;">Operating System</td><td style="padding:4px 0;">%s</td></tr>
                        </table>
                        <p style="margin:0;font-size:13px;line-height:1.5;color:#4B5E56;">If this was you, no further action is needed. If you do not recognize this sign-in, please secure your account immediately.</p>
                      </td>
                    </tr>
                  </table>
                </body>
                </html>
                """.formatted(safeName, safeMethod, safeTime, safeBrowser, safeOs);
    }

    private String renderText(LoginNotificationEvent event) {
        return """
                FairShare Security Notification

                Hi %s,

                We noticed a new sign-in to your FairShare account:
                - Method: %s
                - Time: %s
                - Browser: %s
                - Operating System: %s

                If this was you, no further action is needed. If you do not recognize this sign-in, please secure your account immediately.
                """.formatted(
                event.recipientName(),
                event.authMethod(),
                event.formattedTimestamp(),
                event.browser(),
                event.operatingSystem());
    }

    public record LoginNotificationEvent(
            String recipientEmail,
            String recipientName,
            String authMethod,
            String formattedTimestamp,
            String browser,
            String operatingSystem) {
    }

    public record UserAgentInfo(String browser, String operatingSystem) {
    }
}
