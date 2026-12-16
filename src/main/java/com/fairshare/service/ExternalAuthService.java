package com.fairshare.service;

import com.fairshare.model.AuthProvider;
import com.fairshare.model.ExternalIdentity;
import com.fairshare.model.User;
import com.fairshare.repository.ExternalIdentityRepository;
import com.fairshare.repository.UserRepository;
import java.util.Optional;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ExternalAuthService {

    private final UserRepository userRepository;
    private final ExternalIdentityRepository externalIdentityRepository;

    public ExternalAuthService(
            UserRepository userRepository,
            ExternalIdentityRepository externalIdentityRepository) {
        this.userRepository = userRepository;
        this.externalIdentityRepository = externalIdentityRepository;
    }

    @Transactional
    public User authenticateOrRegisterGoogleUser(
            String subject,
            String rawEmail,
            String rawName,
            boolean emailVerified) {

        validateOidcClaims(subject, rawEmail, emailVerified);
        String normalizedEmail = UserService.normalizeEmail(rawEmail);

        Optional<ExternalIdentity> existingIdentity = externalIdentityRepository
                .findByProviderAndProviderSubject(AuthProvider.GOOGLE, subject);
        if (existingIdentity.isPresent()) {
            return existingIdentity.get().getUser();
        }

        if (userRepository.findByEmail(normalizedEmail).isPresent()) {
            throw new OAuthAccountLinkRequiredException(
                    "An account with this email already exists. Log in with your password first, then link Google from Settings.");
        }

        String displayName = resolveDisplayName(rawName, normalizedEmail);
        try {
            User newUser = userRepository.saveAndFlush(new User(displayName, normalizedEmail, null));
            externalIdentityRepository.saveAndFlush(
                    new ExternalIdentity(newUser, AuthProvider.GOOGLE, subject, normalizedEmail));
            return newUser;
        } catch (DataIntegrityViolationException ex) {
            Optional<ExternalIdentity> concurrentIdentity = externalIdentityRepository
                    .findByProviderAndProviderSubject(AuthProvider.GOOGLE, subject);
            if (concurrentIdentity.isPresent()) {
                return concurrentIdentity.get().getUser();
            }
            if (userRepository.findByEmail(normalizedEmail).isPresent()) {
                throw new OAuthAccountLinkRequiredException(
                        "An account with this email already exists. Log in with your password first, then link Google from Settings.");
            }
            throw ex;
        }
    }

    @Transactional
    public User linkGoogleAccount(
            Long userId,
            String subject,
            String rawEmail,
            boolean emailVerified) {

        validateOidcClaims(subject, rawEmail, emailVerified);
        String normalizedEmail = UserService.normalizeEmail(rawEmail);

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found."));

        Optional<ExternalIdentity> bySubject = externalIdentityRepository
                .findByProviderAndProviderSubject(AuthProvider.GOOGLE, subject);
        if (bySubject.isPresent()) {
            if (!bySubject.get().getUser().getId().equals(userId)) {
                throw new OAuthIdentityConflictException(
                        "This Google account is already linked to another FairShare account.");
            }
            return user;
        }

        Optional<ExternalIdentity> byUser = externalIdentityRepository
                .findByUserIdAndProvider(userId, AuthProvider.GOOGLE);
        if (byUser.isPresent()) {
            throw new OAuthIdentityConflictException(
                    "A Google account is already linked to your FairShare profile.");
        }

        try {
            externalIdentityRepository.saveAndFlush(
                    new ExternalIdentity(user, AuthProvider.GOOGLE, subject, normalizedEmail));
        } catch (DataIntegrityViolationException ex) {
            throw new OAuthIdentityConflictException(
                    "This Google account could not be linked because it is already associated with an account.");
        }
        return user;
    }

    @Transactional
    public void unlinkGoogleAccount(Long userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found."));
        if (!user.hasPassword()) {
            throw new IllegalStateException(
                    "Cannot unlink Google because this account does not have a password configured.");
        }
        externalIdentityRepository.deleteByUserIdAndProvider(userId, AuthProvider.GOOGLE);
    }

    @Transactional(readOnly = true)
    public Optional<ExternalIdentity> findGoogleIdentity(Long userId) {
        return externalIdentityRepository.findByUserIdAndProvider(userId, AuthProvider.GOOGLE);
    }

    private void validateOidcClaims(String subject, String rawEmail, boolean emailVerified) {
        if (subject == null || subject.isBlank()) {
            throw new IllegalArgumentException("Google subject identifier is required.");
        }
        if (!emailVerified) {
            throw new UnverifiedOAuthEmailException("Google account email must be verified.");
        }
        if (rawEmail == null || rawEmail.isBlank()) {
            throw new UnverifiedOAuthEmailException("Google account email is required.");
        }
    }

    private String resolveDisplayName(String rawName, String normalizedEmail) {
        String candidate = rawName != null ? rawName.trim() : "";
        if (candidate.isEmpty()) {
            int atIdx = normalizedEmail.indexOf('@');
            candidate = atIdx > 0 ? normalizedEmail.substring(0, atIdx) : normalizedEmail;
        }
        return candidate.length() > 100 ? candidate.substring(0, 100) : candidate;
    }

    public static class OAuthAccountLinkRequiredException extends RuntimeException {
        public OAuthAccountLinkRequiredException(String message) {
            super(message);
        }
    }

    public static class OAuthIdentityConflictException extends RuntimeException {
        public OAuthIdentityConflictException(String message) {
            super(message);
        }
    }

    public static class UnverifiedOAuthEmailException extends RuntimeException {
        public UnverifiedOAuthEmailException(String message) {
            super(message);
        }
    }
}
