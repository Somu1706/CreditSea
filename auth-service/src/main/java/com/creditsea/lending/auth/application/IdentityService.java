package com.creditsea.lending.auth.application;

import com.creditsea.lending.auth.domain.method.VerificationResult.Verified;
import com.creditsea.lending.auth.domain.model.AuthIdentity;
import com.creditsea.lending.auth.domain.model.User;
import com.creditsea.lending.auth.infrastructure.persistence.AuthIdentityRepository;
import com.creditsea.lending.auth.infrastructure.persistence.UserRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.util.List;

/**
 * Links a verified identity to a user. The first successful sign-in with a mobile number creates
 * the user and the identity together; later sign-ins find them. UNIQUE (identity_type,
 * value_hash) guarantees one user per identity even if two first sign-ins race.
 */
@Service
public class IdentityService {

    private final UserRepository users;
    private final AuthIdentityRepository identities;
    private final TransactionTemplate tx;
    private final Clock clock;

    public IdentityService(UserRepository users, AuthIdentityRepository identities, TransactionTemplate tx, Clock clock) {
        this.users = users;
        this.identities = identities;
        this.tx = tx;
        this.clock = clock;
    }

    public LinkedIdentity findOrCreate(Verified verified) {
        try {
            return tx.execute(status -> identities
                    .findByIdentityTypeAndValueHash(verified.identityType(), verified.valueHash())
                    .map(existing -> {
                        existing.markVerified(clock.instant());
                        return new LinkedIdentity(users.findById(existing.getUserId()).orElseThrow(), existing, false);
                    })
                    .orElseGet(() -> create(verified)));
        } catch (DataIntegrityViolationException concurrentFirstSignIn) {
            return tx.execute(status -> {
                AuthIdentity existing = identities
                        .findByIdentityTypeAndValueHash(verified.identityType(), verified.valueHash()).orElseThrow();
                return new LinkedIdentity(users.findById(existing.getUserId()).orElseThrow(), existing, false);
            });
        }
    }

    public List<AuthIdentity> identitiesOf(String userId) {
        return identities.findByUserIdOrderByCreatedAtAsc(userId);
    }

    public boolean userExists(String userId) {
        return users.existsById(userId);
    }

    private LinkedIdentity create(Verified verified) {
        User user = users.saveAndFlush(User.create());
        AuthIdentity identity = identities.saveAndFlush(AuthIdentity.verified(user.getId(), verified.identityType(),
                verified.valueHash(), verified.value(), verified.masked(), clock.instant()));
        return new LinkedIdentity(user, identity, true);
    }

    public record LinkedIdentity(User user, AuthIdentity identity, boolean newUser) {
    }
}
