package com.fairshare.security;

import com.fairshare.model.User;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.OidcUserInfo;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;

public class FairShareUserDetails implements UserDetails, OidcUser {

    private final Long id;
    private final String name;
    private final String email;
    private final String passwordHash;
    private final boolean hasPassword;
    private final long sessionVersion;
    private final OidcUser oidcUser;

    public FairShareUserDetails(User user) {
        this(user, null);
    }

    public FairShareUserDetails(User user, OidcUser oidcUser) {
        this.id = user.getId();
        this.name = user.getName();
        this.email = user.getEmail();
        this.passwordHash = user.getPasswordHash();
        this.hasPassword = user.hasPassword();
        this.sessionVersion = user.getSessionVersion();
        this.oidcUser = oidcUser;
    }

    public Long getId() {
        return id;
    }

    @Override
    public String getName() {
        return name;
    }

    public String getEmail() {
        return email;
    }

    public boolean isHasPassword() {
        return hasPassword;
    }

    public long getSessionVersion() {
        return sessionVersion;
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return List.of(new SimpleGrantedAuthority("ROLE_USER"));
    }

    @Override
    public String getPassword() {
        return passwordHash;
    }

    @Override
    public String getUsername() {
        return email;
    }

    @Override
    public Map<String, Object> getClaims() {
        return oidcUser != null ? oidcUser.getClaims() : Collections.emptyMap();
    }

    @Override
    public OidcUserInfo getUserInfo() {
        return oidcUser != null ? oidcUser.getUserInfo() : null;
    }

    @Override
    public OidcIdToken getIdToken() {
        return oidcUser != null ? oidcUser.getIdToken() : null;
    }

    @Override
    public Map<String, Object> getAttributes() {
        return oidcUser != null ? oidcUser.getAttributes() : Collections.emptyMap();
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof FairShareUserDetails other)) {
            return false;
        }
        if (id != null || other.id != null) {
            return Objects.equals(id, other.id);
        }
        return Objects.equals(email, other.email);
    }

    @Override
    public int hashCode() {
        return id != null ? id.hashCode() : Objects.hashCode(email);
    }
}
