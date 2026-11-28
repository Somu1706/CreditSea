package com.creditsea.lending.auth.infrastructure.persistence;

import com.creditsea.lending.auth.domain.model.AuthIdentity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface AuthIdentityRepository extends JpaRepository<AuthIdentity, String> {

    Optional<AuthIdentity> findByIdentityTypeAndValueHash(String identityType, String valueHash);

    List<AuthIdentity> findByUserIdOrderByCreatedAtAsc(String userId);
}
