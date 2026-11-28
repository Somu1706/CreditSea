package com.creditsea.lending.auth.infrastructure.sms;

/** Port to an SMS provider. Implementations must never log the message body (it carries the OTP). */
public interface SmsGateway {

    /**
     * @param mobile    10-digit mobile number
     * @param message   text to deliver
     * @param reference our id for the message (the challenge id), so the provider can de-duplicate
     * @return the provider's message id
     * @throws SmsDeliveryException if the provider refused or could not be reached
     */
    String send(String mobile, String message, String reference);

    class SmsDeliveryException extends RuntimeException {
        public SmsDeliveryException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
