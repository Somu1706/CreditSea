package com.creditsea.lending.auth.infrastructure.persistence;

import com.creditsea.lending.auth.domain.model.AuthMethodConfig;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AuthMethodConfigRepository extends JpaRepository<AuthMethodConfig, String> {
}
