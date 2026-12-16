package com.fairshare.repository;

import com.fairshare.model.AuthProvider;
import com.fairshare.model.ExternalIdentity;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ExternalIdentityRepository extends JpaRepository<ExternalIdentity, Long> {

    @EntityGraph(attributePaths = "user")
    Optional<ExternalIdentity> findByProviderAndProviderSubject(AuthProvider provider, String providerSubject);

    Optional<ExternalIdentity> findByUserIdAndProvider(Long userId, AuthProvider provider);

    void deleteByUserIdAndProvider(Long userId, AuthProvider provider);
}
