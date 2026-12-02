package uk.gov.hmcts.reform.pip.account.management.service;

import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import uk.gov.hmcts.reform.pip.account.management.database.MigrationSupportRepository;
import uk.gov.hmcts.reform.pip.account.management.database.SubscriptionListTypeRepository;
import uk.gov.hmcts.reform.pip.account.management.database.SubscriptionRepository;
import uk.gov.hmcts.reform.pip.account.management.database.UserRepository;
import uk.gov.hmcts.reform.pip.account.management.model.account.MigrationUpsertOutcome;
import uk.gov.hmcts.reform.pip.account.management.model.account.MigrationUserUpsertResult;
import uk.gov.hmcts.reform.pip.account.management.model.account.PiUser;
import uk.gov.hmcts.reform.pip.account.management.model.account.UserWithSubscriptions;
import uk.gov.hmcts.reform.pip.account.management.model.subscription.Subscription;
import uk.gov.hmcts.reform.pip.account.management.model.subscription.SubscriptionListType;
import uk.gov.hmcts.reform.pip.account.management.validation.validator.ProvenanceValidator;
import uk.gov.hmcts.reform.pip.model.account.Roles;
import uk.gov.hmcts.reform.pip.model.account.UserProvenances;
import uk.gov.hmcts.reform.pip.model.subscription.Channel;
import uk.gov.hmcts.reform.pip.model.subscription.SearchType;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static uk.gov.hmcts.reform.pip.model.LogBuilder.writeLog;

/**
 * Writes users, with their subscriptions and list types, for the migration support API. Each user is upserted in its
 * own transaction, so a failure for one user never affects the others. This deliberately does not use the existing
 * account and subscription services, as those apply rules (requester checks, replacing subscriptions, overwriting
 * dates, sending emails) that do not apply to a migration.
 */
@Slf4j
@Service
public class MigrationSupportWriteService {
    static final String USER_REQUIRED = "User is required";
    static final String ROLE_NOT_VERIFIED = "roles must be VERIFIED";
    static final String PROVENANCE_NOT_ALLOWED = "userProvenance must be PI_AAD, CFT_IDAM or CRIME_IDAM";
    static final String PROVENANCE_USER_ID_REQUIRED = "provenanceUserId must not be blank";
    static final String EMAIL_REQUIRED = "email is required";
    static final String EMAIL_TOO_LONG = "email must be 254 characters or fewer";
    static final String SUBSCRIPTION_REQUIRED = "subscriptions must not contain null entries";
    static final String SEARCH_TYPE_REQUIRED = "subscription searchType is required";
    static final String SEARCH_VALUE_REQUIRED = "subscription searchValue must not be blank";
    static final String DUPLICATE_USERS = "More than one user already exists for this userProvenance and "
        + "provenanceUserId";
    static final String UNEXPECTED_ERROR = "Unexpected error while saving the user";

    // An EnumSet, as contains(null) is false rather than throwing
    private static final Set<UserProvenances> ALLOWED_PROVENANCES = EnumSet.of(
        UserProvenances.PI_AAD, UserProvenances.CFT_IDAM, UserProvenances.CRIME_IDAM
    );
    private static final int MAX_EMAIL_LENGTH = 254;
    private static final ZoneId UTC = ZoneId.of("UTC");

    private final UserRepository userRepository;
    private final SubscriptionRepository subscriptionRepository;
    private final SubscriptionListTypeRepository subscriptionListTypeRepository;
    private final MigrationSupportRepository migrationSupportRepository;
    private final TransactionTemplate transactionTemplate;

    @Autowired
    public MigrationSupportWriteService(UserRepository userRepository,
                                        SubscriptionRepository subscriptionRepository,
                                        SubscriptionListTypeRepository subscriptionListTypeRepository,
                                        MigrationSupportRepository migrationSupportRepository,
                                        PlatformTransactionManager transactionManager) {
        this.userRepository = userRepository;
        this.subscriptionRepository = subscriptionRepository;
        this.subscriptionListTypeRepository = subscriptionListTypeRepository;
        this.migrationSupportRepository = migrationSupportRepository;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    /**
     * Create or update each user, and add any of their subscriptions and list types that do not already exist.
     * Existing email, names, role, provenance and subscriptions are never changed or removed.
     *
     * @param users The users to upsert.
     * @param dryRun If true, every user is processed then rolled back, so nothing is written.
     * @return One result per user, in request order.
     */
    public List<MigrationUserUpsertResult> upsertUsersWithSubscriptions(List<UserWithSubscriptions> users,
                                                                        boolean dryRun) {
        List<MigrationUserUpsertResult> results = IntStream.range(0, users.size())
            .mapToObj(index -> upsertUser(index, users.get(index), dryRun))
            .toList();

        log.info(writeLog(String.format(
            "Migration support upsert of %d users%s: %d created, %d updated, %d unchanged, %d rejected",
            results.size(), dryRun ? " (dry run, rolled back)" : "",
            countOutcome(results, MigrationUpsertOutcome.CREATED),
            countOutcome(results, MigrationUpsertOutcome.UPDATED),
            countOutcome(results, MigrationUpsertOutcome.UNCHANGED),
            countOutcome(results, MigrationUpsertOutcome.REJECTED)
        )));
        return results;
    }

    private MigrationUserUpsertResult upsertUser(int index, UserWithSubscriptions request, boolean dryRun) {
        PiUser user = request == null ? null : request.getUser();
        List<String> errors = validate(request);
        if (!errors.isEmpty()) {
            log.info(writeLog(String.format("Migration support upsert rejected the user at index %d: %d errors",
                                            index, errors.size())));
            return rejected(user, errors);
        }

        try {
            MigrationUserUpsertResult result = transactionTemplate.execute(status -> {
                MigrationUserUpsertResult upsertResult = upsertValidUser(request);
                if (dryRun) {
                    status.setRollbackOnly();
                }
                return upsertResult;
            });
            logResult(Objects.requireNonNull(result), dryRun);
            return result;
        } catch (RuntimeException e) {
            log.error(writeLog(String.format("Migration support upsert failed for the user at index %d: %s",
                                             index, e.getClass().getSimpleName())));
            return rejected(user, List.of(UNEXPECTED_ERROR));
        }
    }

    private static List<String> validate(UserWithSubscriptions request) {
        if (request == null || request.getUser() == null) {
            return List.of(USER_REQUIRED);
        }

        PiUser user = request.getUser();
        List<String> errors = new ArrayList<>();
        if (!Roles.VERIFIED.equals(user.getRoles())) {
            errors.add(ROLE_NOT_VERIFIED);
        } else if (!ALLOWED_PROVENANCES.contains(user.getUserProvenance())
            || !ProvenanceValidator.checkRoles(user)) {
            errors.add(PROVENANCE_NOT_ALLOWED);
        }

        if (StringUtils.isBlank(user.getProvenanceUserId())) {
            errors.add(PROVENANCE_USER_ID_REQUIRED);
        }

        if (StringUtils.isBlank(user.getEmail())) {
            errors.add(EMAIL_REQUIRED);
        } else if (user.getEmail().length() > MAX_EMAIL_LENGTH) {
            errors.add(EMAIL_TOO_LONG);
        }

        if (request.getSubscriptions() != null) {
            request.getSubscriptions().stream()
                .flatMap(MigrationSupportWriteService::validateSubscription)
                .distinct()
                .forEach(errors::add);
        }
        return errors;
    }

    private static Stream<String> validateSubscription(Subscription subscription) {
        if (subscription == null) {
            return Stream.of(SUBSCRIPTION_REQUIRED);
        }

        List<String> errors = new ArrayList<>();
        if (subscription.getSearchType() == null) {
            errors.add(SEARCH_TYPE_REQUIRED);
        }
        if (StringUtils.isBlank(subscription.getSearchValue())) {
            errors.add(SEARCH_VALUE_REQUIRED);
        }
        return errors.stream();
    }

    private static MigrationUserUpsertResult rejected(PiUser user, List<String> errors) {
        return new MigrationUserUpsertResult(
            user == null ? null : user.getUserProvenance(),
            user == null ? null : user.getProvenanceUserId(),
            null,
            MigrationUpsertOutcome.REJECTED,
            0,
            0,
            errors
        );
    }

    private MigrationUserUpsertResult upsertValidUser(UserWithSubscriptions request) {
        PiUser supplied = request.getUser();
        String userProvenance = supplied.getUserProvenance().name();

        // Serialises concurrent upserts of the same identity, so only one of them can create the user
        migrationSupportRepository.acquireTransactionLock(userProvenance + ":" + supplied.getProvenanceUserId());

        List<PiUser> existingUsers = userRepository.findExistingByProvenanceId(supplied.getProvenanceUserId(),
                                                                                userProvenance);
        if (existingUsers.size() > 1) {
            return rejected(supplied, List.of(DUPLICATE_USERS));
        }

        UUID userId;
        boolean isChanged;
        MigrationUpsertOutcome outcome;
        if (existingUsers.isEmpty()) {
            userId = createUser(supplied);
            isChanged = true;
            outcome = MigrationUpsertOutcome.CREATED;
        } else {
            PiUser existingUser = existingUsers.getFirst();
            userId = existingUser.getUserId();
            isChanged = updateDates(existingUser, supplied);
            outcome = MigrationUpsertOutcome.UPDATED;
        }

        int subscriptionsCreated = addMissingSubscriptions(userId, request.getSubscriptions());
        int listTypesAdded = mergeListTypes(userId, request.getSubscriptionListType());

        if (!isChanged && subscriptionsCreated == 0 && listTypesAdded == 0) {
            outcome = MigrationUpsertOutcome.UNCHANGED;
        }

        return new MigrationUserUpsertResult(supplied.getUserProvenance(), supplied.getProvenanceUserId(), userId,
                                             outcome, subscriptionsCreated, listTypesAdded, List.of());
    }

    private UUID createUser(PiUser supplied) {
        UUID userId = chooseUserId(supplied.getUserId());
        LocalDateTime now = LocalDateTime.now(UTC);

        migrationSupportRepository.insertUser(
            userId,
            supplied.getUserProvenance().name(),
            supplied.getProvenanceUserId(),
            supplied.getEmail(),
            supplied.getRoles().name(),
            supplied.getForenames(),
            supplied.getSurname(),
            Optional.ofNullable(supplied.getCreatedDate()).orElse(now),
            Optional.ofNullable(supplied.getLastVerifiedDate()).orElse(now),
            Optional.ofNullable(supplied.getLastSignedInDate()).orElse(now)
        );
        return userId;
    }

    private UUID chooseUserId(UUID suppliedUserId) {
        if (suppliedUserId != null && userRepository.findByUserId(suppliedUserId).isEmpty()) {
            return suppliedUserId;
        }
        return UUID.randomUUID();
    }

    /**
     * Move the last signed in and last verified dates forward, never back.
     *
     * @return Whether either date was changed.
     */
    private boolean updateDates(PiUser existingUser, PiUser supplied) {
        boolean isChanged = false;
        if (isLater(supplied.getLastSignedInDate(), existingUser.getLastSignedInDate())) {
            existingUser.setLastSignedInDate(supplied.getLastSignedInDate());
            isChanged = true;
        }
        if (isLater(supplied.getLastVerifiedDate(), existingUser.getLastVerifiedDate())) {
            existingUser.setLastVerifiedDate(supplied.getLastVerifiedDate());
            isChanged = true;
        }

        if (isChanged) {
            userRepository.save(existingUser);
        }
        return isChanged;
    }

    private static boolean isLater(LocalDateTime supplied, LocalDateTime existing) {
        return supplied != null && (existing == null || supplied.isAfter(existing));
    }

    /**
     * Insert each supplied subscription that the user does not already have for the same search type and value.
     * Existing subscriptions are never replaced or deleted.
     *
     * @return The number of subscriptions created.
     */
    private int addMissingSubscriptions(UUID userId, List<Subscription> suppliedSubscriptions) {
        if (suppliedSubscriptions == null || suppliedSubscriptions.isEmpty()) {
            return 0;
        }

        Set<SubscriptionKey> existingKeys = new HashSet<>();
        subscriptionRepository.findByUserId(userId).forEach(subscription -> existingKeys.add(
            new SubscriptionKey(subscription.getSearchType(), subscription.getSearchValue())
        ));

        int subscriptionsCreated = 0;
        for (Subscription supplied : suppliedSubscriptions) {
            if (existingKeys.add(new SubscriptionKey(supplied.getSearchType(), supplied.getSearchValue()))) {
                subscriptionRepository.save(newSubscription(userId, supplied));
                subscriptionsCreated++;
            }
        }
        return subscriptionsCreated;
    }

    private static Subscription newSubscription(UUID userId, Subscription supplied) {
        Subscription subscription = new Subscription();
        subscription.setUserId(userId);
        subscription.setSearchType(supplied.getSearchType());
        subscription.setSearchValue(supplied.getSearchValue());
        subscription.setChannel(supplied.getChannel() == null ? Channel.EMAIL : supplied.getChannel());
        subscription.setCaseNumber(supplied.getCaseNumber());
        subscription.setCaseName(supplied.getCaseName());
        subscription.setLocationName(supplied.getLocationName());

        // As SubscriptionService.createSubscription: the supplied created date, defaulting to now, is also used as
        // the last updated date
        if (supplied.getCreatedDate() != null) {
            subscription.setCreatedDate(supplied.getCreatedDate());
        }
        subscription.setLastUpdatedDate(subscription.getCreatedDate());
        return subscription;
    }

    /**
     * Add the supplied list types and list languages to the user's subscription list type, creating it if needed.
     * Existing values are never removed.
     *
     * @return The number of list type and list language values added.
     */
    private int mergeListTypes(UUID userId, SubscriptionListType supplied) {
        if (supplied == null) {
            return 0;
        }

        Optional<SubscriptionListType> existing = subscriptionListTypeRepository.findByUserId(userId);
        List<String> existingListTypes = existing.map(SubscriptionListType::getListType).orElse(null);
        List<String> existingListLanguages = existing.map(SubscriptionListType::getListLanguage).orElse(null);

        List<String> newListTypes = newValues(existingListTypes, supplied.getListType());
        List<String> newListLanguages = newValues(existingListLanguages, supplied.getListLanguage());
        int listTypesAdded = newListTypes.size() + newListLanguages.size();
        if (listTypesAdded == 0) {
            return 0;
        }

        SubscriptionListType subscriptionListType = existing.orElseGet(() -> new SubscriptionListType(
            userId, List.of(), List.of()
        ));
        subscriptionListType.setListType(concat(existingListTypes, newListTypes));
        subscriptionListType.setListLanguage(concat(existingListLanguages, newListLanguages));
        subscriptionListTypeRepository.save(subscriptionListType);
        return listTypesAdded;
    }

    private static List<String> newValues(List<String> existingValues, List<String> suppliedValues) {
        if (suppliedValues == null) {
            return List.of();
        }

        Set<String> existingSet = existingValues == null ? Set.of() : new HashSet<>(existingValues);
        return suppliedValues.stream()
            .filter(Objects::nonNull)
            .filter(value -> !existingSet.contains(value))
            .distinct()
            .toList();
    }

    private static List<String> concat(List<String> existingValues, List<String> newValues) {
        List<String> values = existingValues == null ? new ArrayList<>() : new ArrayList<>(existingValues);
        values.addAll(newValues);
        return values;
    }

    private static void logResult(MigrationUserUpsertResult result, boolean dryRun) {
        if (result.getUserId() == null) {
            log.info(writeLog(String.format("Migration support upsert rejected a user: %d errors",
                                            result.getErrors().size())));
            return;
        }

        log.info(writeLog(result.getUserId(), String.format(
            "Migration support upsert %s%s: %d subscriptions created, %d list type values added",
            result.getOutcome(), dryRun ? " (dry run, rolled back)" : "",
            result.getSubscriptionsCreated(), result.getListTypesAdded()
        )));
    }

    private static long countOutcome(List<MigrationUserUpsertResult> results, MigrationUpsertOutcome outcome) {
        return results.stream().filter(result -> result.getOutcome() == outcome).count();
    }

    private record SubscriptionKey(SearchType searchType, String searchValue) {
    }
}
