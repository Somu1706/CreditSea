package com.creditsea.lending.bff.context;

/** The signed-in user's borrower record, as needed for routing: id and lifecycle status. */
public record CustomerContext(String customerId, String status) {
}
