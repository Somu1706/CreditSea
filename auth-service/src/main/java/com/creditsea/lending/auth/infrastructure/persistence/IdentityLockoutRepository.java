package com.creditsea.lending.auth.infrastructure.persistence;

import com.creditsea.lending.auth.domain.model.IdentityLockout;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface IdentityLockoutRepository extends JpaRepository<IdentityLockout, IdentityLockout.Key> {

    @Query("select l from IdentityLockout l where l.identityHash = :identityHash and l.authType = :authType")
    Optional<IdentityLockout> find(@Param("identityHash") String identityHash, @Param("authType") String authType);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from IdentityLockout l where l.identityHash = :identityHash and l.authType = :authType")
    Optional<IdentityLockout> findForUpdate(@Param("identityHash") String identityHash, @Param("authType") String authType);
}
