package com.creditsea.lending.kyc.application.workflow.ckyc;

import com.creditsea.lending.commons.masking.Masking;
import com.creditsea.lending.kyc.application.workflow.KycJob;
import com.creditsea.lending.kyc.application.workflow.KycWorkflow;
import com.creditsea.lending.kyc.application.workflow.ResilientProviderCaller;
import com.creditsea.lending.kyc.application.workflow.WorkflowOutcome;
import com.creditsea.lending.kyc.application.workflow.WorkflowOutcome.Address;
import com.creditsea.lending.kyc.application.workflow.WorkflowOutcome.Document;
import com.creditsea.lending.kyc.application.workflow.WorkflowOutcome.Match;
import com.creditsea.lending.kyc.domain.KycDecision;
import com.creditsea.lending.kyc.domain.matching.NameMatcher;
import com.creditsea.lending.kyc.infrastructure.provider.CersaiClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;

/**
 * Central KYC through the CERSAI registry:
 * <ol>
 *     <li><b>SEARCH</b> by PAN and date of birth: found (with a 14-digit CKYC number) or not found</li>
 *     <li><b>DOWNLOAD</b> the record: name, date of birth, gender, photo reference, addresses</li>
 *     <li><b>MATCH</b> against the customer's profile: fuzzy name score against the configured
 *         threshold, exact date of birth, gender recorded for information</li>
 *     <li><b>DECIDE</b>: VERIFIED if name and date of birth pass, REJECTED otherwise; FAILED if the
 *         registry could not be used</li>
 * </ol>
 */
@Component
public class CkycWorkflow implements KycWorkflow {

    public static final String TYPE = "CKYC";
    static final String SEARCH = "SEARCH";
    static final String DOWNLOAD = "DOWNLOAD";
    static final String MATCH = "MATCH";
    static final String DECIDE = "DECIDE";

    private final CersaiClient cersai;
    private final ResilientProviderCaller caller;
    private final JsonMapper json;

    public CkycWorkflow(CersaiClient cersai, ResilientProviderCaller caller, JsonMapper json) {
        this.cersai = cersai;
        this.caller = caller;
        this.json = json;
    }

    @Override
    public String kycType() {
        return TYPE;
    }

    @Override
    public List<String> stepNames() {
        return List.of(SEARCH, DOWNLOAD, MATCH, DECIDE);
    }

    @Override
    public WorkflowOutcome run(KycJob job) {
        KycJob.CustomerIdentity customer = job.customer();
        Map<String, Object> masked = Map.of("pan", Masking.pan(customer.pan()));

        // 1. SEARCH
        job.steps().start(SEARCH);
        ResilientProviderCaller.Result search = caller.call(job, SEARCH, "CKYC_SEARCH",
                json.writeValueAsString(Map.of("pan", customer.pan(), "dateOfBirth", customer.dateOfBirth().toString())),
                masked, () -> cersai.search(customer.pan(), customer.dateOfBirth()));
        if (!search.succeeded()) {
            return endEarly(job, SEARCH, WorkflowOutcome.failed(search.failureReason()));
        }
        if (!"FOUND".equals(search.body().path("status").asString(""))) {
            job.steps().succeed(SEARCH);
            return endEarly(job, null, WorkflowOutcome.rejected("CKYC_NOT_FOUND"));
        }
        String ckycNumber = search.body().path("ckycNumber").asString();
        job.steps().succeed(SEARCH);

        // 2. DOWNLOAD
        job.steps().start(DOWNLOAD);
        ResilientProviderCaller.Result download = caller.call(job, DOWNLOAD, "CKYC_DOWNLOAD",
                json.writeValueAsString(Map.of("ckycNumber", ckycNumber, "dateOfBirth", customer.dateOfBirth().toString())),
                Map.of("ckycNumber", maskCkyc(ckycNumber)), () -> cersai.download(ckycNumber, customer.dateOfBirth()));
        if (!download.succeeded()) {
            return endEarly(job, DOWNLOAD, WorkflowOutcome.failed(download.failureReason()));
        }
        JsonNode record = download.body();
        job.steps().succeed(DOWNLOAD);

        // 3. MATCH
        job.steps().start(MATCH);
        BigDecimal threshold = BigDecimal.valueOf(job.params().path("nameMatchThreshold").asDouble(0.85));
        BigDecimal nameScore = NameMatcher.score(customer.fullName(), record.path("fullName").asString(""));
        boolean namePasses = nameScore.compareTo(threshold) >= 0;
        boolean dobPasses = customer.dateOfBirth().equals(parseDate(record.path("dateOfBirth").asString("")));
        boolean genderAgrees = genderCode(customer.gender()).equals(record.path("gender").asString(""));
        List<Match> matches = List.of(
                new Match("NAME", NameMatcher.ALGORITHM, nameScore, threshold, namePasses),
                new Match("DOB", "EXACT", dobPasses ? BigDecimal.ONE : BigDecimal.ZERO, BigDecimal.ONE, dobPasses),
                new Match("GENDER", "EXACT_INFORMATIONAL", genderAgrees ? BigDecimal.ONE : BigDecimal.ZERO, null, genderAgrees));
        job.steps().succeed(MATCH);

        // 4. DECIDE
        job.steps().start(DECIDE);
        KycDecision decision = namePasses && dobPasses ? KycDecision.VERIFIED : KycDecision.REJECTED;
        String reason = decision == KycDecision.VERIFIED ? "CKYC_VERIFIED"
                : !namePasses && !dobPasses ? "NAME_AND_DOB_MISMATCH"
                : !namePasses ? "NAME_MISMATCH" : "DOB_MISMATCH";
        job.steps().succeed(DECIDE);

        String photo = record.path("photoReference").asString(null);
        return new WorkflowOutcome(decision, reason, ckycNumber, json.writeValueAsString(record), matches,
                photo == null ? List.of() : List.of(new Document("PHOTO", photo, "image/jpeg")),
                decision == KycDecision.VERIFIED ? permanentAddress(record) : null, "CKYC");
    }

    private static WorkflowOutcome endEarly(KycJob job, String failedStep, WorkflowOutcome outcome) {
        if (failedStep != null) {
            job.steps().fail(failedStep, outcome.reason(), "Registry call did not succeed");
        }
        job.steps().skipRemaining();
        return outcome;
    }

    /** The registry's PERMANENT address (falling back to the first one) becomes the KYC-sourced address. */
    private static Address permanentAddress(JsonNode record) {
        JsonNode chosen = null;
        for (JsonNode address : record.path("addresses")) {
            if (chosen == null || "PERMANENT".equals(address.path("type").asString(""))) {
                chosen = address;
                if ("PERMANENT".equals(address.path("type").asString(""))) {
                    break;
                }
            }
        }
        if (chosen == null) {
            return null;
        }
        return new Address(chosen.path("line1").asString(""), chosen.path("line2").asString(null),
                chosen.path("city").asString(""), chosen.path("district").asString(null),
                chosen.path("state").asString(""), chosen.path("pincode").asString(""));
    }

    private static LocalDate parseDate(String value) {
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static String genderCode(String gender) {
        return switch (gender == null ? "" : gender) {
            case "MALE" -> "M";
            case "FEMALE" -> "F";
            case "TRANSGENDER" -> "T";
            default -> "O";
        };
    }

    static String maskCkyc(String ckycNumber) {
        return ckycNumber == null || ckycNumber.length() < 4 ? "XXXX" : "XXXXXXXXXX" + ckycNumber.substring(ckycNumber.length() - 4);
    }
}
