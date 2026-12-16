package com.fairshare.security;

import com.fairshare.model.PersistentLogin;
import com.fairshare.repository.PersistentLoginRepository;
import java.util.Date;
import org.springframework.security.web.authentication.rememberme.PersistentRememberMeToken;
import org.springframework.security.web.authentication.rememberme.PersistentTokenRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class JpaPersistentTokenRepository implements PersistentTokenRepository {

    private final PersistentLoginRepository persistentLoginRepository;

    public JpaPersistentTokenRepository(PersistentLoginRepository persistentLoginRepository) {
        this.persistentLoginRepository = persistentLoginRepository;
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

    @Override
    @Transactional
    public void updateToken(String series, String tokenValue, Date lastUsed) {
        persistentLoginRepository.findById(series).ifPresent(entity -> {
            entity.setToken(tokenValue);
            entity.setLastUsed(lastUsed.toInstant());
            persistentLoginRepository.save(entity);
        });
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
