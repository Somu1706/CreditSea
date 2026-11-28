package com.creditsea.lending.mock.cersai;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"CERSAI_API_KEY=key", "mock.cersai.timeout-scenario-delay=50ms"})
@AutoConfigureMockMvc
class MockCersaiRegistryTest {

    @Autowired
    MockMvc mvc;

    @ParameterizedTest
    @CsvSource({"ABCPV1234K,FOUND", "ABCPN2345L,NOT_FOUND", "ABCPM3456M,NAME_MISMATCH", "ABCPD4567N,DOB_MISMATCH",
            "ABCPT5678P,TIMEOUT", "ABCPR6789Q,TRANSIENT_THEN_FOUND", "ABCPE7890R,ERROR", "ABCPZ9999Z,NOT_FOUND"})
    void scenarioFollowsTheFirstDigitOfThePan(String pan, Scenario expected) {
        assertThat(Scenario.forPan(pan)).isEqualTo(expected);
    }

    @Test
    void foundRecordsDownloadWithA14DigitCkycNumber() throws Exception {
        String body = search("ABCPV1234K").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FOUND"))
                .andReturn().getResponse().getContentAsString();
        String ckyc = body.replaceAll(".*\"ckycNumber\":\"(\\d+)\".*", "$1");
        assertThat(ckyc).hasSize(14);

        mvc.perform(post("/cersai/v1/download").header("X-Api-Key", "key").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ckycNumber\":\"" + ckyc + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fullName").value("RAHUL KUMAR VERMA"))
                .andExpect(jsonPath("$.dateOfBirth").value("1990-05-15"))
                .andExpect(jsonPath("$.addresses[0].type").value("PERMANENT"));
    }

    @Test
    void transientScenarioFailsTwiceThenSucceeds() throws Exception {
        search("XYZPR6111Q").andExpect(status().isServiceUnavailable());
        search("XYZPR6111Q").andExpect(status().isServiceUnavailable());
        search("XYZPR6111Q").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("FOUND"));
    }

    @Test
    void errorTimeoutAndAuthenticationBehaviours() throws Exception {
        search("ABCPE7890R").andExpect(status().isInternalServerError());
        search("ABCPT5678P").andExpect(status().isGatewayTimeout());
        mvc.perform(post("/cersai/v1/search").contentType(MediaType.APPLICATION_JSON).content("{\"pan\":\"ABCPV1234K\"}"))
                .andExpect(status().isUnauthorized());
    }

    private ResultActions search(String pan) throws Exception {
        return mvc.perform(post("/cersai/v1/search").header("X-Api-Key", "key").contentType(MediaType.APPLICATION_JSON)
                .content("{\"pan\":\"" + pan + "\",\"dateOfBirth\":\"1990-05-15\"}"));
    }
}
