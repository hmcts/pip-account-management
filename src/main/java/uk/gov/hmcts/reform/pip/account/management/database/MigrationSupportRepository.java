package uk.gov.hmcts.reform.pip.account.management.database;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import uk.gov.hmcts.reform.pip.account.management.model.account.PiUser;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Queries used only by the migration support API. These must be called within an existing transaction.
 */
public interface MigrationSupportRepository extends Repository<PiUser, UUID> {

    /**
     * Take a transaction-scoped advisory lock on the given key, blocking until it is available. The lock is released
     * when the surrounding transaction commits or rolls back. The void result of pg_advisory_xact_lock is selected
     * from, rather than returned, as Hibernate cannot map the Postgres void type.
     *
     * @param key The key to lock on.
     * @return Always 1.
     */
    @Query(value = "SELECT 1 FROM pg_advisory_xact_lock(hashtext(:key))", nativeQuery = true)
    Integer acquireTransactionLock(@Param("key") String key);

    /**
     * Insert a user with a chosen user ID. PiUser.userId is not insertable through JPA, so a native insert is used.
     *
     * @return The number of rows inserted.
     */
    @Modifying
    @Query(value = "INSERT INTO pi_user (user_id, user_provenance, provenance_user_id, email, roles, forenames, "
        + "surname, created_date, last_verified_date, last_signed_in_date) "
        + "VALUES (:userId, :userProvenance, :provenanceUserId, :email, :roles, :forenames, :surname, "
        + ":createdDate, :lastVerifiedDate, :lastSignedInDate)",
        nativeQuery = true)
    int insertUser(@Param("userId") UUID userId,
                   @Param("userProvenance") String userProvenance,
                   @Param("provenanceUserId") String provenanceUserId,
                   @Param("email") String email,
                   @Param("roles") String roles,
                   @Param("forenames") String forenames,
                   @Param("surname") String surname,
                   @Param("createdDate") LocalDateTime createdDate,
                   @Param("lastVerifiedDate") LocalDateTime lastVerifiedDate,
                   @Param("lastSignedInDate") LocalDateTime lastSignedInDate);
}
