package com.creditsea.lending.bff;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * BFF: the only public entry point. Routes come from MySQL, each route carries an ordered list of
 * rules (auth, customer-status preconditions, rate limits), and every response is shaped into one
 * envelope regardless of which downstream service answered.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class BffApplication {

    public static void main(String[] args) {
        SpringApplication.run(BffApplication.class, args);
    }
}
