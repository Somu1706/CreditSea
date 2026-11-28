package com.creditsea.lending.kyc.domain.matching;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

/** Fuzzy name matching against the 0.85 threshold used for CKYC. */
class NameMatcherTest {

    static final BigDecimal THRESHOLD = new BigDecimal("0.85");

    @ParameterizedTest(name = "\"{0}\" matches \"{1}\"")
    @CsvSource({
            "Rahul Kumar Verma, RAHUL KUMAR VERMA",        // case
            "Mr. Rahul Kumar Verma, RAHUL KUMAR VERMA",    // honorific, punctuation
            "Verma Rahul Kumar, RAHUL KUMAR VERMA",        // order
            "R K Verma, RAHUL KUMAR VERMA",                // initials
            "Rahul Verma, RAHUL KUMAR VERMA",              // omitted middle name
            "Rahul Kumar Varma, RAHUL KUMAR VERMA",        // spelling variant
            "Raahul Kumar Verma, RAHUL KUMAR VERMA",       // transliteration
            "Shri  Rahul  K.  Verma, RAHUL KUMAR VERMA"    // spacing, abbreviations
    })
    void acceptsTheSamePersonWrittenDifferently(String customer, String registry) {
        assertThat(NameMatcher.score(customer, registry)).isGreaterThanOrEqualTo(THRESHOLD);
    }

    @ParameterizedTest(name = "\"{0}\" does not match \"{1}\"")
    @CsvSource({
            "Rahul Kumar Verma, SURESH IYER",
            "Priya Sharma, RAHUL KUMAR VERMA",
            "Rahul Kumar Verma, ROHIT KUMAR SHARMA",
            "Anil Verma, RAHUL KUMAR VERMA"
    })
    void rejectsDifferentPeople(String customer, String registry) {
        assertThat(NameMatcher.score(customer, registry)).isLessThan(THRESHOLD);
    }

    @Test
    void identicalNamesScoreOneAndEmptyNamesZero() {
        assertThat(NameMatcher.score("Rahul Kumar Verma", "RAHUL KUMAR VERMA")).isEqualByComparingTo("1.0000");
        assertThat(NameMatcher.score("", "RAHUL")).isEqualByComparingTo("0");
        assertThat(NameMatcher.score("Mr.", "RAHUL")).isEqualByComparingTo("0");
    }

    @Test
    void jaroWinklerMatchesReferenceValues() {
        assertThat(NameMatcher.jaroWinkler("MARTHA", "MARHTA")).isCloseTo(0.9611, org.assertj.core.data.Offset.offset(0.0001));
        assertThat(NameMatcher.jaroWinkler("DIXON", "DICKSONX")).isCloseTo(0.8133, org.assertj.core.data.Offset.offset(0.0001));
    }
}
