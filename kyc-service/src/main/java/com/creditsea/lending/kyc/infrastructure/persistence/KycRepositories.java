package com.creditsea.lending.kyc.infrastructure.persistence;

import com.creditsea.lending.kyc.domain.model.KycCustomerStatus;
import com.creditsea.lending.kyc.domain.model.KycDocument;
import com.creditsea.lending.kyc.domain.model.KycMatchResult;
import com.creditsea.lending.kyc.domain.model.KycProviderExchange;
import com.creditsea.lending.kyc.domain.model.KycRequestStep;
import com.creditsea.lending.kyc.domain.model.KycResult;
import com.creditsea.lending.kyc.domain.model.KycType;
import com.creditsea.lending.kyc.domain.model.KycTypeConfig;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

/** The smaller kyc_db repositories, each a plain Spring Data interface. */
public final class KycRepositories {

    private KycRepositories() {
    }

    public interface KycTypeRepository extends JpaRepository<KycType, String> {
    }

    public interface KycTypeConfigRepository extends JpaRepository<KycTypeConfig, String> {

        @Query("""
                select c from KycTypeConfig c
                where c.kycType = :kycType and c.partnerCode in (:partnerCode, 'DEFAULT') and c.active = true
                order by case when c.partnerCode = 'DEFAULT' then 1 else 0 end""")
        List<KycTypeConfig> findActive(@Param("kycType") String kycType, @Param("partnerCode") String partnerCode);
    }

    public interface KycRequestStepRepository extends JpaRepository<KycRequestStep, String> {
        List<KycRequestStep> findByRequestIdOrderBySeqAsc(String requestId);
    }

    public interface KycProviderExchangeRepository extends JpaRepository<KycProviderExchange, String> {
        List<KycProviderExchange> findByRequestIdOrderByCreatedAtAsc(String requestId);
    }

    public interface KycResultRepository extends JpaRepository<KycResult, String> {
    }

    public interface KycMatchResultRepository extends JpaRepository<KycMatchResult, String> {
        List<KycMatchResult> findByRequestIdOrderByAttributeAsc(String requestId);
    }

    public interface KycDocumentRepository extends JpaRepository<KycDocument, String> {
    }

    public interface KycCustomerStatusRepository extends JpaRepository<KycCustomerStatus, String> {

        @Lock(LockModeType.PESSIMISTIC_WRITE)
        @Query("select s from KycCustomerStatus s where s.customerId = :customerId")
        Optional<KycCustomerStatus> findForUpdate(@Param("customerId") String customerId);
    }
}
