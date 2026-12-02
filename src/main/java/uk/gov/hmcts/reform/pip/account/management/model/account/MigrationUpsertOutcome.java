package uk.gov.hmcts.reform.pip.account.management.model.account;

/**
 * The outcome of upserting a single user through the migration support API.
 */
public enum MigrationUpsertOutcome {
    CREATED,
    UPDATED,
    UNCHANGED,
    REJECTED
}
