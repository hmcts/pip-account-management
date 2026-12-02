package uk.gov.hmcts.reform.pip.account.management.model.account;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import uk.gov.hmcts.reform.pip.model.account.UserProvenances;

import java.util.List;
import java.util.UUID;

/**
 * The result of upserting a single user, with their subscriptions and list types, through the migration support API.
 * Errors are fixed text only, and never contain the email or names of the user.
 */
@Data
@AllArgsConstructor
@NoArgsConstructor
public class MigrationUserUpsertResult {

    private UserProvenances userProvenance;

    private String provenanceUserId;

    /**
     * The ID of the created or matched user. Null when the user is rejected.
     */
    private UUID userId;

    private MigrationUpsertOutcome outcome;

    private int subscriptionsCreated;

    /**
     * The number of list type and list language values newly added to the user's subscription list type.
     */
    private int listTypesAdded;

    private List<String> errors;
}
