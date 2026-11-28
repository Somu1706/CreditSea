package com.creditsea.lending.mock.cersai;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Simulates the CERSAI CKYC registry search and download APIs, with scenarios selected by the PAN
 * (found, not found, name mismatch, DOB mismatch, timeout, transient failure, permanent error).
 */
@SpringBootApplication
public class MockCersaiRegistryApplication {

    public static void main(String[] args) {
        SpringApplication.run(MockCersaiRegistryApplication.class, args);
    }
}
