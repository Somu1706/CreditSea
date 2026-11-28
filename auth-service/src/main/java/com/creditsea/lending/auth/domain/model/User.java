package com.creditsea.lending.auth.domain.model;

import com.creditsea.lending.commons.id.Ids;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

/** A person who has authenticated at least once. {@link #getId()} is the stable user id other services link to. */
@Entity
@Table(name = "users")
public class User {

    public enum Status { ACTIVE, LOCKED, DISABLED }

    @Id
    private String id;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false)
    private Status status;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private Long version;

    protected User() {
    }

    public static User create() {
        User user = new User();
        user.id = Ids.newId();
        user.status = Status.ACTIVE;
        return user;
    }

    public boolean canSignIn() {
        return status == Status.ACTIVE;
    }

    public String getId() {
        return id;
    }

    public Status getStatus() {
        return status;
    }
}
