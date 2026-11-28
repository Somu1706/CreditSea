package com.creditsea.lending.auth.infrastructure.persistence;

import com.creditsea.lending.auth.domain.model.AuthAuditEvent;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AuthAuditEventRepository extends JpaRepository<AuthAuditEvent, Long> {

    List<AuthAuditEvent> findByIdentityHashOrderByIdAsc(String identityHash);
}
