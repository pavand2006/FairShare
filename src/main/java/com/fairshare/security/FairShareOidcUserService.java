package com.fairshare.security;

import com.fairshare.model.User;
import com.fairshare.repository.UserRepository;
import com.fairshare.service.ExternalAuthService;
import com.fairshare.service.ExternalAuthService.OAuthAccountLinkRequiredException;
import com.fairshare.service.ExternalAuthService.OAuthIdentityConflictException;
import com.fairshare.service.ExternalAuthService.UnverifiedOAuthEmailException;
import jakarta.servlet.http.HttpSession;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@Service
public class FairShareOidcUserService implements OAuth2UserService<OidcUserRequest, OidcUser> {

    private static final Logger log = LoggerFactory.getLogger(FairShareOidcUserService.class);

    public static final String SESSION_GOOGLE_LINK_USER_ID = "FAIRSHARE_GOOGLE_LINK_USER_ID";
    public static final String SESSION_GOOGLE_LINK_COMPLETED = "FAIRSHARE_GOOGLE_LINK_COMPLETED";
    public static final String SESSION_GOOGLE_REMEMBER_ME = "FAIRSHARE_GOOGLE_REMEMBER_ME";

    private final ExternalAuthService externalAuthService;
    private final UserRepository userRepository;
    private final OidcUserService delegate = new OidcUserService();

    public FairShareOidcUserService(
            ExternalAuthService externalAuthService,
            UserRepository userRepository) {
        this.externalAuthService = externalAuthService;
        this.userRepository = userRepository;
    }

    @Override
    public OidcUser loadUser(OidcUserRequest userRequest) throws OAuth2AuthenticationException {
        OidcUser oidcUser = delegate.loadUser(userRequest);
        return processOidcUser(oidcUser);
    }

    public FairShareUserDetails processOidcUser(OidcUser oidcUser) {
        String subject = oidcUser.getSubject();
        String email = oidcUser.getEmail();
        boolean emailVerified = Boolean.TRUE.equals(oidcUser.getEmailVerified());
        String fullName = oidcUser.getFullName();

        HttpSession session = currentSession(false);
        Long linkUserId = null;
        if (session != null) {
            Object rawLinkId = session.getAttribute(SESSION_GOOGLE_LINK_USER_ID);
            session.removeAttribute(SESSION_GOOGLE_LINK_USER_ID);
            if (rawLinkId instanceof Long id) {
                linkUserId = id;
            }
        }

        try {
            if (linkUserId != null) {
                Authentication currentAuth = SecurityContextHolder.getContext().getAuthentication();
                if (currentAuth == null
                        || !currentAuth.isAuthenticated()
                        || !(currentAuth.getPrincipal() instanceof FairShareUserDetails currentUser)
                        || !currentUser.getId().equals(linkUserId)) {
                    throw new OAuth2AuthenticationException(new OAuth2Error(
                            "link_session_invalid",
                            "Your account linking session expired. Please log in and try again.",
                            null));
                }
                Optional<Long> currentVersion = userRepository.findSessionVersionById(linkUserId);
                if (currentVersion.isEmpty() || currentVersion.get() != currentUser.getSessionVersion()) {
                    throw new OAuth2AuthenticationException(new OAuth2Error(
                            "link_session_invalid",
                            "Your account linking session expired. Please log in and try again.",
                            null));
                }
                User linkedUser = externalAuthService.linkGoogleAccount(linkUserId, subject, email, emailVerified);
                if (session != null) {
                    session.setAttribute(SESSION_GOOGLE_LINK_COMPLETED, Boolean.TRUE);
                }
                return new FairShareUserDetails(linkedUser, oidcUser);
            }

            User user = externalAuthService.authenticateOrRegisterGoogleUser(
                    subject, email, fullName, emailVerified);
            return new FairShareUserDetails(user, oidcUser);
        } catch (UnverifiedOAuthEmailException ex) {
            throw new OAuth2AuthenticationException(
                    new OAuth2Error("unverified_email", ex.getMessage(), null), ex);
        } catch (OAuthAccountLinkRequiredException ex) {
            throw new OAuth2AuthenticationException(
                    new OAuth2Error("account_exists_unlinked", ex.getMessage(), null), ex);
        } catch (OAuthIdentityConflictException ex) {
            throw new OAuth2AuthenticationException(
                    new OAuth2Error("google_already_linked", ex.getMessage(), null), ex);
        } catch (IllegalArgumentException ex) {
            throw new OAuth2AuthenticationException(
                    new OAuth2Error("invalid_oidc_user", ex.getMessage(), null), ex);
        } catch (OAuth2AuthenticationException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            log.error("Unexpected error while processing Google OIDC authentication: {}", ex.getClass().getSimpleName());
            throw new OAuth2AuthenticationException(
                    new OAuth2Error("oauth_processing_failed", "Unable to complete Google sign-in.", null), ex);
        }
    }

    private HttpSession currentSession(boolean create) {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
            return attrs.getRequest().getSession(create);
        }
        return null;
    }
}
