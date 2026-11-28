package com.creditsea.lending.commons.crypto;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/**
 * JPA converter that encrypts a String column on write and decrypts it on read. Use with
 * {@code @Convert(converter = EncryptedStringConverter.class)}.
 *
 * <p>Spring Boot hands Hibernate a Spring-aware bean container, so this converter is created by
 * Spring and receives the {@link FieldEncryptor} through its constructor.
 */
@Converter
public class EncryptedStringConverter implements AttributeConverter<String, String> {

    private final FieldEncryptor encryptor;

    public EncryptedStringConverter(FieldEncryptor encryptor) {
        this.encryptor = encryptor;
    }

    @Override
    public String convertToDatabaseColumn(String attribute) {
        return encryptor.encrypt(attribute);
    }

    @Override
    public String convertToEntityAttribute(String dbData) {
        return encryptor.decrypt(dbData);
    }
}
