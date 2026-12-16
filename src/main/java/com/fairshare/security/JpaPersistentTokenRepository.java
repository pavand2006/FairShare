package com.fairshare.security;

import com.fairshare.model.PersistentLogin;
import com.fairshare.model.User;
import com.fairshare.repository.PersistentLoginRepository;
import com.fairshare.repository.UserRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Date;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.security.web.authentication.rememberme.CookieTheftException;
import org.springframework.security.web.authentication.rememberme.PersistentRememberMeToken;
import org.springframework.security.web.authentication.rememberme.PersistentTokenRepository;
import org.springframework.security.web.authentication.rememberme.RememberMeAuthenticationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class JpaPersistentTokenRepository implements PersistentTokenRepository {

    private final PersistentLoginRepository persistentLoginRepository;
    private final UserRepository userRepository;

    public JpaPersistentTokenRepository(
            PersistentLoginRepository persistentLoginRepository,
            UserRepository userRepository) {
        this.persistentLoginRepository = persistentLoginRepository;
        this.userRepository = userRepository;
    }

    @Override
    @Transactional
    public void createNewToken(PersistentRememberMeToken token) {
        PersistentLogin entity = new PersistentLogin(
                token.getSeries(),
                token.getUsername(),
                token.getTokenValue(),
                token.getDate().toInstant()
        );
        persistentLoginRepository.save(entity);
    }

    /**
     * Atomically verifies the user's persisted sessionVersion under the same users-row lock used by
     * password reset before persisting a new remember-me token, preventing stale auth from issuing
     * usable persistent tokens after a reset.
     */
    @Transactional
    public boolean createNewTokenIfSessionVersionMatches(
            PersistentRememberMeToken token,
            Long userId,
            long expectedSessionVersion) {
        User user = userRepository.findByIdForUpdate(userId).orElse(null);
        if (user == null || user.getSessionVersion() != expectedSessionVersion) {
            return false;
        }
        PersistentLogin entity = new PersistentLogin(
                token.getSeries(),
                user.getEmail(),
                token.getTokenValue(),
                token.getDate().toInstant()
        );
        persistentLoginRepository.saveAndFlush(entity);
        return true;
    }

    /**
     * Atomically validates, checks expiry, and rotates a persistent remember-me token while holding
     * the users-row lock (matching password reset lock ordering). Theft detection commits token
     * revocation even when throwing {@link CookieTheftException}.
     */
    @Transactional(noRollbackFor = CookieTheftException.class)
    public FairShareUserDetails rotateToken(
            String series,
            String presentedToken,
            String newTokenValue,
            int tokenValiditySeconds) {
        String username = persistentLoginRepository.findUsernameBySeries(series)
                .orElseThrow(() -> new RememberMeAuthenticationException(
                        "No persistent token found for series id: " + series));

        Long userId = userRepository.findByEmail(username)
                .map(User::getId)
                .orElseThrow(() -> new RememberMeAuthenticationException("Remember-me user no longer exists."));

        // Lock User row first to match PasswordResetService lock order and serialize against resets.
        User user = userRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> new RememberMeAuthenticationException("Remember-me user no longer exists."));

        PersistentLogin entity = persistentLoginRepository.findBySeriesForUpdate(series)
                .orElseThrow(() -> new RememberMeAuthenticationException(
                        "No persistent token found for series id: " + series));

        if (presentedToken == null || !MessageDigest.isEqual(
                presentedToken.getBytes(StandardCharsets.UTF_8),
                entity.getToken().getBytes(StandardCharsets.UTF_8))) {
            persistentLoginRepository.deleteByUsername(user.getEmail());
            throw new CookieTheftException(
                    "Invalid remember-me token (Series/token) mismatch. Implies previous cookie theft attack.");
        }

        Instant now = Instant.now();
        if (entity.getLastUsed().plusSeconds(tokenValiditySeconds).isBefore(now)) {
            throw new RememberMeAuthenticationException("Remember-me login has expired");
        }

        entity.setToken(newTokenValue);
        entity.setLastUsed(now);
        persistentLoginRepository.saveAndFlush(entity);
        return new FairShareUserDetails(user);
    }

    @Override
    @Transactional
    public void updateToken(String series, String tokenValue, Date lastUsed) {
        int updated = persistentLoginRepository.updateTokenBySeries(series, tokenValue, lastUsed.toInstant());
        if (updated != 1) {
            throw new DataRetrievalFailureException("Persistent login token no longer exists.");
        }
    }

    @Override
    @Transactional(readOnly = true)
    public PersistentRememberMeToken getTokenForSeries(String seriesId) {
        return persistentLoginRepository.findById(seriesId)
                .map(entity -> new PersistentRememberMeToken(
                        entity.getUsername(),
                        entity.getSeries(),
                        entity.getToken(),
                        Date.from(entity.getLastUsed())
                ))
                .orElse(null);
    }

    @Override
    @Transactional
    public void removeUserTokens(String username) {
        persistentLoginRepository.deleteByUsername(username);
    }
}
