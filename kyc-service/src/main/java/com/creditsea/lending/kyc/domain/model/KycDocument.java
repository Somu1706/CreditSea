package com.creditsea.lending.kyc.domain.model;

import com.creditsea.lending.commons.id.Ids;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** Reference to a document gathered during verification (content is stored elsewhere). */
@Entity
@Table(name = "kyc_documents")
public class KycDocument {

    @Id
    private String id;

    @Column(name = "request_id", nullable = false, updatable = false)
    private String requestId;

    @Column(name = "doc_type", nullable = false, updatable = false)
    private String docType;

    @Column(name = "storage_ref", nullable = false, updatable = false)
    private String storageRef;

    @Column(name = "mime_type", updatable = false)
    private String mimeType;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected KycDocument() {
    }

    public KycDocument(String requestId, String docType, String storageRef, String mimeType, Instant createdAt) {
        this.id = Ids.newId();
        this.requestId = requestId;
        this.docType = docType;
        this.storageRef = storageRef;
        this.mimeType = mimeType;
        this.createdAt = createdAt;
    }
}
