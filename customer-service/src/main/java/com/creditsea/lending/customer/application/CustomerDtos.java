package com.creditsea.lending.customer.application;

import com.creditsea.lending.customer.application.validation.EligibleDateOfBirth;
import com.creditsea.lending.customer.application.validation.ValidPan;
import com.creditsea.lending.customer.domain.model.CustomerAddress.AddressData;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** Request and response bodies of the Customer internal API. */
public final class CustomerDtos {

    public static final String NAME_REGEX = "^[A-Za-z][A-Za-z .'-]*$";
    public static final String NAME_MESSAGE = "may contain only letters, spaces, dots, apostrophes and hyphens";
    public static final String GENDER_REGEX = "(?i)^(MALE|FEMALE|TRANSGENDER|OTHER)$";
    public static final String GENDER_MESSAGE = "must be one of MALE, FEMALE, TRANSGENDER, OTHER";
    public static final String PINCODE_REGEX = "^[1-9][0-9]{5}$";

    private CustomerDtos() {
    }

    public record AddressRequest(
            @NotBlank @Size(max = 200) String line1,
            @Size(max = 200) String line2,
            @NotBlank @Size(max = 100) String city,
            @Size(max = 100) String district,
            @NotBlank @Size(max = 100) String state,
            @NotBlank @Pattern(regexp = PINCODE_REGEX, message = "must be a 6-digit Indian PIN code") String pincode) {

        public AddressData toData() {
            return new AddressData(line1.trim(), line2 == null ? null : line2.trim(), city.trim(),
                    district == null ? null : district.trim(), state.trim(), pincode);
        }
    }

    public record RegisterCustomerRequest(
            @NotBlank @Size(min = 2, max = 100) @Pattern(regexp = NAME_REGEX, message = NAME_MESSAGE) String fullName,
            @NotBlank @EligibleDateOfBirth String dateOfBirth,
            @NotBlank @Pattern(regexp = GENDER_REGEX, message = GENDER_MESSAGE) String gender,
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @ValidPan String pan,
            @NotNull @Valid AddressRequest currentAddress) {
    }

    /** Partial update: only fields present in the body change. Name, DOB and PAN are locked once KYC starts. */
    public record UpdateCustomerRequest(
            @Size(min = 2, max = 100) @Pattern(regexp = NAME_REGEX, message = NAME_MESSAGE) String fullName,
            @EligibleDateOfBirth String dateOfBirth,
            @Pattern(regexp = GENDER_REGEX, message = GENDER_MESSAGE) String gender,
            @Email @Size(max = 254) String email,
            @ValidPan String pan,
            @Valid AddressRequest currentAddress) {
    }

    public record StatusUpdateRequest(
            @NotBlank @Pattern(regexp = "^(REGISTERED|KYC_PENDING|KYC_VERIFIED|KYC_REJECTED)$") String targetStatus,
            @NotBlank @Size(max = 100) String reason,
            String referenceId,
            @NotBlank @Size(max = 36) String eventId,
            @Size(max = 30) String addressSource,
            @Valid AddressRequest kycAddress) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AddressResponse(String addressId, String type, String source, String line1, String line2, String city,
                                  String district, String state, String pincode, String country, String kycRequestId,
                                  boolean active, Instant createdAt) {
    }

    public record CustomerResponse(String customerId, String userId, String fullName, LocalDate dateOfBirth,
                                   String gender, String email, String pan, String mobile, String status,
                                   Instant kycVerifiedAt, List<AddressResponse> addresses, long version,
                                   Instant createdAt, Instant updatedAt) {
    }

    public record CustomerSummaryResponse(String customerId, String userId, String status, long version) {
    }

    /** Unmasked identity data for KYC matching; only the KYC Service may receive it. */
    public record KycProfileResponse(String customerId, String fullName, LocalDate dateOfBirth, String gender, String pan) {
    }

    public record StatusHistoryResponse(String fromStatus, String toStatus, String changedBy, String reason,
                                        String referenceId, Instant changedAt) {
    }
}
