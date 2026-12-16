package com.fairshare.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Arrays;
import java.util.Date;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.web.authentication.rememberme.InvalidCookieException;
import org.springframework.security.web.authentication.rememberme.PersistentRememberMeToken;
import org.springframework.security.web.authentication.rememberme.PersistentTokenBasedRememberMeServices;

/**
 * Remember-me service that serializes token creation and rotation against password reset using
 * the persisted {@code users.session_version} under the {@code users} row lock.
 */
public class FairShareRememberMeServices extends PersistentTokenBasedRememberMeServices {

    private final JpaPersistentTokenRepository jpaTokenRepository;

    public FairShareRememberMeServices(
            String key,
            UserDetailsService userDetailsService,
            JpaPersistentTokenRepository tokenRepository) {
        super(key, userDetailsService, tokenRepository);
        this.jpaTokenRepository = tokenRepository;
    }

    @Override
    protected UserDetails processAutoLoginCookie(
            String[] cookieTokens,
            HttpServletRequest request,
            HttpServletResponse response) {
        if (cookieTokens.length != 2) {
            throw new InvalidCookieException(
                    "Cookie token did not contain 2 tokens, but contained '" + Arrays.asList(cookieTokens) + "'");
        }

        String series = cookieTokens[0];
        String presentedToken = cookieTokens[1];
        String newTokenValue = generateTokenData();

        FairShareUserDetails userDetails = jpaTokenRepository.rotateToken(
                series, presentedToken, newTokenValue, getTokenValiditySeconds());
        setCookie(new String[]{series, newTokenValue}, getTokenValiditySeconds(), request, response);
        return userDetails;
    }

    @Override
    protected void onLoginSuccess(
            HttpServletRequest request,
            HttpServletResponse response,
            Authentication successfulAuthentication) {
        issueTokenIfCurrent(request, response, successfulAuthentication);
    }

    /**
     * Attempts to persist and emit a remember-me token only when the authenticating principal's
     * {@code sessionVersion} still matches the database. Returns {@code false} when stale.
     */
    public boolean issueTokenIfCurrent(
            HttpServletRequest request,
            HttpServletResponse response,
            Authentication successfulAuthentication) {
        if (successfulAuthentication == null
                || !(successfulAuthentication.getPrincipal() instanceof FairShareUserDetails userDetails)
                || userDetails.getId() == null) {
            super.onLoginSuccess(request, response, successfulAuthentication);
            return true;
        }

        PersistentRememberMeToken newToken = new PersistentRememberMeToken(
                userDetails.getUsername(),
                generateSeriesData(),
                generateTokenData(),
                new Date());

        boolean created = jpaTokenRepository.createNewTokenIfSessionVersionMatches(
                newToken, userDetails.getId(), userDetails.getSessionVersion());
        if (!created) {
            cancelCookie(request, response);
            return false;
        }

        setCookie(new String[]{newToken.getSeries(), newToken.getTokenValue()},
                getTokenValiditySeconds(), request, response);
        return true;
    }

    public void cancelRememberMeCookie(HttpServletRequest request, HttpServletResponse response) {
        cancelCookie(request, response);
    }
}
