package com.creditsea.lending.commons.crypto;

/** Encryption or decryption failed. Messages never include plaintext or key material. */
public class CryptoException extends RuntimeException {

    public CryptoException(String message) {
        super(message);
    }

    public CryptoException(String message, Throwable cause) {
        super(message, cause);
    }
}
