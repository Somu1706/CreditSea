package com.creditsea.lending.mock.sms;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class MockSmsProviderTest {

    static final String SEND = "{\"to\":\"9876543210\",\"message\":\"Your CreditSea login code is 482913. It expires in 5 minutes.\",\"reference\":\"c1\"}";

    @Nested
    @SpringBootTest(properties = "SMS_API_KEY=key")
    @AutoConfigureMockMvc
    @ActiveProfiles("dev")
    class DevProfile {

        @Autowired
        MockMvc mvc;

        @Test
        void deliversAndExposesTheOtpForTests() throws Exception {
            mvc.perform(post("/v1/sms/send").header("X-Api-Key", "key").contentType(MediaType.APPLICATION_JSON).content(SEND))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("QUEUED"));

            mvc.perform(get("/dev/messages/latest").param("mobile", "9876543210"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.otp").value("482913"));
        }

        @Test
        void rejectsWrongApiKeyAndSimulatesCarrierFailure() throws Exception {
            mvc.perform(post("/v1/sms/send").header("X-Api-Key", "nope").contentType(MediaType.APPLICATION_JSON).content(SEND))
                    .andExpect(status().isUnauthorized());
            mvc.perform(post("/v1/sms/send").header("X-Api-Key", "key").contentType(MediaType.APPLICATION_JSON)
                            .content(SEND.replace("9876543210", "9000000000")))
                    .andExpect(status().isServiceUnavailable());
        }
    }

    @Nested
    @SpringBootTest(properties = "SMS_API_KEY=key")
    @AutoConfigureMockMvc
    @ActiveProfiles("prod")
    class ProductionProfile {

        @Autowired
        MockMvc mvc;

        @Test
        void otpLookupDoesNotExist() throws Exception {
            mvc.perform(post("/v1/sms/send").header("X-Api-Key", "key").contentType(MediaType.APPLICATION_JSON).content(SEND))
                    .andExpect(status().isOk());

            mvc.perform(get("/dev/messages/latest").param("mobile", "9876543210")).andExpect(status().isNotFound());
        }
    }
}
