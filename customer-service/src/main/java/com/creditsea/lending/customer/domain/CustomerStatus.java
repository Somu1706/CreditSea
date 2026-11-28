package com.creditsea.lending.customer.domain;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Borrower lifecycle. Allowed transitions:
 * <pre>
 *   REGISTERED   ──► KYC_PENDING
 *   KYC_PENDING  ──► KYC_VERIFIED | KYC_REJECTED | REGISTERED (technical failure: back to the start)
 *   KYC_REJECTED ──► KYC_PENDING   (retry)
 *   KYC_VERIFIED       terminal
 * </pre>
 * Only the KYC Service drives transitions after registration.
 */
public enum CustomerStatus {
    REGISTERED, KYC_PENDING, KYC_VERIFIED, KYC_REJECTED;

    private static final Map<CustomerStatus, Set<CustomerStatus>> ALLOWED = Map.of(
            REGISTERED, EnumSet.of(KYC_PENDING),
            KYC_PENDING, EnumSet.of(KYC_VERIFIED, KYC_REJECTED, REGISTERED),
            KYC_REJECTED, EnumSet.of(KYC_PENDING),
            KYC_VERIFIED, EnumSet.noneOf(CustomerStatus.class));

    public boolean canTransitionTo(CustomerStatus target) {
        return ALLOWED.get(this).contains(target);
    }

    /** Identity fields (name, date of birth, PAN) may change only before KYC starts or after a rejection. */
    public boolean identityFieldsEditable() {
        return this == REGISTERED || this == KYC_REJECTED;
    }
}
