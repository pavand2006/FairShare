package com.fairshare.service;

import com.fairshare.model.AuthProvider;
import com.fairshare.model.ExternalIdentity;
import com.fairshare.model.User;
import com.fairshare.repository.ExternalIdentityRepository;
import com.fairshare.repository.UserRepository;
import java.util.Optional;
import org.hibernate.Hibernate;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class ExternalAuthService {

    private final UserRepository userRepository;
    private final ExternalIdentityRepository externalIdentityRepository;
    private final TransactionTemplate readOnlyNewTx;
    private final TransactionTemplate writeNewTx;

    public ExternalAuthService(
            UserRepository userRepository,
            ExternalIdentityRepository externalIdentityRepository,
            PlatformTransactionManager transactionManager) {
        this.userRepository = userRepository;
        this.externalIdentityRepository = externalIdentityRepository;

        TransactionTemplate readTemplate = new TransactionTemplate(transactionManager);
        readTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        readTemplate.setReadOnly(true);
        this.readOnlyNewTx = readTemplate;

        TransactionTemplate writeTemplate = new TransactionTemplate(transactionManager);
        writeTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.writeNewTx = writeTemplate;
    }

    public User authenticateOrRegisterGoogleUser(
            String subject,
            String rawEmail,
            String rawName,
            boolean emailVerified) {

        validateOidcClaims(subject, rawEmail, emailVerified);
        String normalizedEmail = UserService.normalizeEmail(rawEmail);

        Optional<User> existing = findExistingGoogleOrThrowConflict(subject, normalizedEmail);
        if (existing.isPresent()) {
            return existing.get();
        }

        String displayName = resolveDisplayName(rawName, normalizedEmail);
        try {
            return writeNewTx.execute(status -> {
                User newUser = userRepository.saveAndFlush(new User(displayName, normalizedEmail, null));
                externalIdentityRepository.saveAndFlush(
                        new ExternalIdentity(newUser, AuthProvider.GOOGLE, subject, normalizedEmail));
                return newUser;
            });
        } catch (DataIntegrityViolationException ex) {
            // Insert transaction has rolled back cleanly; run conflict recovery in a fresh transaction
            // so PostgreSQL does not reject queries with SQLSTATE 25P02 (aborted transaction).
            return findExistingGoogleOrThrowConflict(subject, normalizedEmail)
                    .orElseThrow(() -> ex);
        }
    }

    private Optional<User> findExistingGoogleOrThrowConflict(String subject, String normalizedEmail) {
        return readOnlyNewTx.execute(status -> {
            Optional<ExternalIdentity> existingIdentity = externalIdentityRepository
                    .findByProviderAndProviderSubject(AuthProvider.GOOGLE, subject);
            if (existingIdentity.isPresent()) {
                User user = existingIdentity.get().getUser();
                Hibernate.initialize(user);
                return Optional.of(user);
            }
            Optional<User> byEmail = userRepository.findByEmail(normalizedEmail);
            if (byEmail.isPresent()) {
                User existingUser = byEmail.get();
                Optional<ExternalIdentity> linkedGoogle = externalIdentityRepository
                        .findByUserIdAndProvider(existingUser.getId(), AuthProvider.GOOGLE);
                if (linkedGoogle.isPresent() && subject.equals(linkedGoogle.get().getProviderSubject())) {
                    return Optional.of(existingUser);
                }
                throw new OAuthAccountLinkRequiredException(
                        "An account with this email already exists. Log in with your password first, then link Google from Settings.");
            }
            return Optional.empty();
        });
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
