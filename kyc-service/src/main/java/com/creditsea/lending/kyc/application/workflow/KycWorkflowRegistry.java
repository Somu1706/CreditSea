package com.creditsea.lending.kyc.application.workflow;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Finds the workflow bean for a KYC type. Every {@link KycWorkflow} bean registers itself. */
@Component
public class KycWorkflowRegistry {

    private final Map<String, KycWorkflow> workflows;

    public KycWorkflowRegistry(List<KycWorkflow> workflows) {
        this.workflows = workflows.stream().collect(Collectors.toUnmodifiableMap(
                w -> w.kycType().toUpperCase(Locale.ROOT), Function.identity()));
    }

    public Optional<KycWorkflow> find(String kycType) {
        return Optional.ofNullable(kycType == null ? null : workflows.get(kycType.toUpperCase(Locale.ROOT)));
    }
}
