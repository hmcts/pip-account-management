package uk.gov.hmcts.reform.pip.account.management.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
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
import uk.gov.hmcts.reform.pip.model.account.Roles;
import uk.gov.hmcts.reform.pip.model.account.UserProvenances;
import uk.gov.hmcts.reform.pip.model.subscription.Channel;
import uk.gov.hmcts.reform.pip.model.subscription.SearchType;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MigrationSupportWriteServiceTest {
    private static final UUID SUPPLIED_USER_ID = UUID.randomUUID();
    private static final UUID EXISTING_USER_ID = UUID.randomUUID();
    private static final String PROVENANCE_USER_ID = "provenance-user-id";
    private static final String EMAIL = "migrated.user@justice.gov.uk";
    private static final String FORENAMES = "Forename-Migrated";
    private static final String SURNAME = "Surname-Migrated";
    private static final String LOCK_KEY = "CFT_IDAM:" + PROVENANCE_USER_ID;

    private static final LocalDateTime CREATED_DATE = LocalDateTime.of(2023, 3, 1, 9, 0, 0);
    private static final LocalDateTime EARLIER_DATE = LocalDateTime.of(2024, 1, 1, 10, 0, 0);
    private static final LocalDateTime LATER_DATE = LocalDateTime.of(2024, 6, 1, 10, 0, 0);

    private static final String LIST_TYPE_A = "CIVIL_DAILY_CAUSE_LIST";
    private static final String LIST_TYPE_B = "FAMILY_DAILY_CAUSE_LIST";
    private static final String ENGLISH = "ENGLISH";
    private static final String WELSH = "WELSH";

    @Mock
    private UserRepository userRepository;

    @Mock
    private SubscriptionRepository subscriptionRepository;

    @Mock
    private SubscriptionListTypeRepository subscriptionListTypeRepository;

    @Mock
    private MigrationSupportRepository migrationSupportRepository;

    @Mock
    private PlatformTransactionManager transactionManager;

    @InjectMocks
    private MigrationSupportWriteService migrationSupportWriteService;

    @BeforeEach
    void setup() {
        lenient().when(transactionManager.getTransaction(any()))
            .thenAnswer(invocation -> new SimpleTransactionStatus());
    }

    private static PiUser suppliedUser() {
        PiUser user = new PiUser();
        user.setUserId(SUPPLIED_USER_ID);
        user.setUserProvenance(UserProvenances.CFT_IDAM);
        user.setProvenanceUserId(PROVENANCE_USER_ID);
        user.setEmail(EMAIL);
        user.setRoles(Roles.VERIFIED);
        user.setForenames(FORENAMES);
        user.setSurname(SURNAME);
        user.setCreatedDate(CREATED_DATE);
        user.setLastVerifiedDate(LATER_DATE);
        user.setLastSignedInDate(LATER_DATE);
        return user;
    }

    private static PiUser existingUser(LocalDateTime lastSignedInDate, LocalDateTime lastVerifiedDate) {
        PiUser user = new PiUser();
        user.setUserId(EXISTING_USER_ID);
        user.setUserProvenance(UserProvenances.CFT_IDAM);
        user.setProvenanceUserId(PROVENANCE_USER_ID);
        user.setEmail("existing.email@justice.gov.uk");
        user.setRoles(Roles.VERIFIED);
        user.setForenames("Existing");
        user.setSurname("Name");
        user.setCreatedDate(CREATED_DATE);
        user.setLastVerifiedDate(lastVerifiedDate);
        user.setLastSignedInDate(lastSignedInDate);
        return user;
    }

    private static UserWithSubscriptions request(PiUser user) {
        return new UserWithSubscriptions(user, List.of(), null);
    }

    private static Subscription subscription(SearchType searchType, String searchValue) {
        Subscription subscription = new Subscription();
        subscription.setSearchType(searchType);
        subscription.setSearchValue(searchValue);
        subscription.setChannel(Channel.EMAIL);
        return subscription;
    }

    private void givenNoExistingUser() {
        when(userRepository.findExistingByProvenanceId(PROVENANCE_USER_ID, UserProvenances.CFT_IDAM.name()))
            .thenReturn(List.of());
    }

    private void givenExistingUser(PiUser existingUser) {
        when(userRepository.findExistingByProvenanceId(PROVENANCE_USER_ID, UserProvenances.CFT_IDAM.name()))
            .thenReturn(List.of(existingUser));
    }

    private MigrationUserUpsertResult upsertOne(UserWithSubscriptions request, boolean dryRun) {
        List<MigrationUserUpsertResult> results =
            migrationSupportWriteService.upsertUsersWithSubscriptions(List.of(request), dryRun);
        assertThat(results).hasSize(1);
        return results.getFirst();
    }

    private List<TransactionStatus> committedStatuses(int count) {
        ArgumentCaptor<TransactionStatus> captor = ArgumentCaptor.forClass(TransactionStatus.class);
        verify(transactionManager, times(count)).commit(captor.capture());
        return captor.getAllValues();
    }

    @Test
    void testMissingUserIsCreatedWithSuppliedIdAndDates() {
        givenNoExistingUser();
        when(userRepository.findByUserId(SUPPLIED_USER_ID)).thenReturn(Optional.empty());

        MigrationUserUpsertResult result = upsertOne(request(suppliedUser()), false);

        assertThat(result.getOutcome()).isEqualTo(MigrationUpsertOutcome.CREATED);
        assertThat(result.getUserId()).isEqualTo(SUPPLIED_USER_ID);
        assertThat(result.getUserProvenance()).isEqualTo(UserProvenances.CFT_IDAM);
        assertThat(result.getProvenanceUserId()).isEqualTo(PROVENANCE_USER_ID);
        assertThat(result.getErrors()).isEmpty();

        verify(migrationSupportRepository).acquireTransactionLock(LOCK_KEY);
        verify(migrationSupportRepository).insertUser(
            SUPPLIED_USER_ID, "CFT_IDAM", PROVENANCE_USER_ID, EMAIL, "VERIFIED", FORENAMES, SURNAME,
            CREATED_DATE, LATER_DATE, LATER_DATE
        );
        verify(userRepository, never()).save(any());
        assertThat(committedStatuses(1).getFirst().isRollbackOnly()).isFalse();
    }

    @Test
    void testSuppliedIdAlreadyUsedGeneratesNewId() {
        givenNoExistingUser();
        when(userRepository.findByUserId(SUPPLIED_USER_ID)).thenReturn(Optional.of(new PiUser()));

        MigrationUserUpsertResult result = upsertOne(request(suppliedUser()), false);

        ArgumentCaptor<UUID> userIdCaptor = ArgumentCaptor.forClass(UUID.class);
        verify(migrationSupportRepository).insertUser(userIdCaptor.capture(), anyString(), anyString(), anyString(),
                                                      anyString(), anyString(), anyString(), any(), any(), any());
        assertThat(userIdCaptor.getValue()).isNotNull().isNotEqualTo(SUPPLIED_USER_ID);
        assertThat(result.getOutcome()).isEqualTo(MigrationUpsertOutcome.CREATED);
        assertThat(result.getUserId()).isEqualTo(userIdCaptor.getValue());
    }

    @Test
    void testNoSuppliedIdGeneratesNewIdAndDatesDefaultToNow() {
        givenNoExistingUser();
        PiUser user = suppliedUser();
        user.setUserId(null);
        user.setCreatedDate(null);
        user.setLastVerifiedDate(null);
        user.setLastSignedInDate(null);
        LocalDateTime before = LocalDateTime.now(ZoneId.of("UTC"));

        MigrationUserUpsertResult result = upsertOne(request(user), false);

        LocalDateTime after = LocalDateTime.now(ZoneId.of("UTC"));
        ArgumentCaptor<UUID> userIdCaptor = ArgumentCaptor.forClass(UUID.class);
        ArgumentCaptor<LocalDateTime> createdCaptor = ArgumentCaptor.forClass(LocalDateTime.class);
        ArgumentCaptor<LocalDateTime> verifiedCaptor = ArgumentCaptor.forClass(LocalDateTime.class);
        ArgumentCaptor<LocalDateTime> signedInCaptor = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(migrationSupportRepository).insertUser(userIdCaptor.capture(), anyString(), anyString(), anyString(),
                                                      anyString(), anyString(), anyString(), createdCaptor.capture(),
                                                      verifiedCaptor.capture(), signedInCaptor.capture());
        verify(userRepository, never()).findByUserId(any());

        assertThat(result.getUserId()).isEqualTo(userIdCaptor.getValue()).isNotNull();
        assertThat(List.of(createdCaptor.getValue(), verifiedCaptor.getValue(), signedInCaptor.getValue()))
            .allSatisfy(date -> assertThat(date).isBetween(before, after));
    }

    @Test
    void testExistingUserWithLaterSignInDateIsUpdatedWithoutChangingIdentity() {
        PiUser existingUser = existingUser(EARLIER_DATE, LATER_DATE);
        givenExistingUser(existingUser);

        MigrationUserUpsertResult result = upsertOne(request(suppliedUser()), false);

        assertThat(result.getOutcome()).isEqualTo(MigrationUpsertOutcome.UPDATED);
        assertThat(result.getUserId()).isEqualTo(EXISTING_USER_ID);

        ArgumentCaptor<PiUser> savedCaptor = ArgumentCaptor.forClass(PiUser.class);
        verify(userRepository).save(savedCaptor.capture());
        PiUser saved = savedCaptor.getValue();
        assertThat(saved.getUserId()).isEqualTo(EXISTING_USER_ID);
        assertThat(saved.getLastSignedInDate()).isEqualTo(LATER_DATE);
        assertThat(saved.getLastVerifiedDate()).isEqualTo(LATER_DATE);
        assertThat(saved.getEmail()).isEqualTo("existing.email@justice.gov.uk");
        assertThat(saved.getForenames()).isEqualTo("Existing");
        assertThat(saved.getSurname()).isEqualTo("Name");
        assertThat(saved.getRoles()).isEqualTo(Roles.VERIFIED);
        assertThat(saved.getUserProvenance()).isEqualTo(UserProvenances.CFT_IDAM);
        assertThat(saved.getCreatedDate()).isEqualTo(CREATED_DATE);

        verify(migrationSupportRepository).acquireTransactionLock(LOCK_KEY);
        verify(migrationSupportRepository, never()).insertUser(any(), any(), any(), any(), any(), any(), any(),
                                                               any(), any(), any());
    }

    @Test
    void testExistingUserWithLaterVerifiedDateOnlyMovesThatDateForward() {
        PiUser existingUser = existingUser(LATER_DATE, EARLIER_DATE);
        givenExistingUser(existingUser);
        PiUser supplied = suppliedUser();
        supplied.setLastSignedInDate(EARLIER_DATE);

        MigrationUserUpsertResult result = upsertOne(request(supplied), false);

        assertThat(result.getOutcome()).isEqualTo(MigrationUpsertOutcome.UPDATED);
        verify(userRepository).save(existingUser);
        assertThat(existingUser.getLastSignedInDate()).isEqualTo(LATER_DATE);
        assertThat(existingUser.getLastVerifiedDate()).isEqualTo(LATER_DATE);
    }

    @Test
    void testExistingUserWithEarlierDatesIsUnchanged() {
        PiUser existingUser = existingUser(LATER_DATE, LATER_DATE);
        givenExistingUser(existingUser);
        PiUser supplied = suppliedUser();
        supplied.setLastSignedInDate(EARLIER_DATE);
        supplied.setLastVerifiedDate(null);

        MigrationUserUpsertResult result = upsertOne(request(supplied), false);

        assertThat(result.getOutcome()).isEqualTo(MigrationUpsertOutcome.UNCHANGED);
        assertThat(result.getUserId()).isEqualTo(EXISTING_USER_ID);
        assertThat(result.getSubscriptionsCreated()).isZero();
        assertThat(result.getListTypesAdded()).isZero();
        verify(userRepository, never()).save(any());
        assertThat(existingUser.getLastSignedInDate()).isEqualTo(LATER_DATE);
    }

    @Test
    void testExistingUserWithNoStoredSignInDateIsUpdated() {
        givenExistingUser(existingUser(null, LATER_DATE));

        assertThat(upsertOne(request(suppliedUser()), false).getOutcome()).isEqualTo(MigrationUpsertOutcome.UPDATED);
    }

    @Test
    void testMoreThanOneExistingUserIsRejected() {
        when(userRepository.findExistingByProvenanceId(PROVENANCE_USER_ID, UserProvenances.CFT_IDAM.name()))
            .thenReturn(List.of(existingUser(EARLIER_DATE, EARLIER_DATE), existingUser(EARLIER_DATE, EARLIER_DATE)));

        MigrationUserUpsertResult result = upsertOne(request(suppliedUser()), false);

        assertThat(result.getOutcome()).isEqualTo(MigrationUpsertOutcome.REJECTED);
        assertThat(result.getErrors()).containsExactly(MigrationSupportWriteService.DUPLICATE_USERS);
        assertThat(result.getUserId()).isNull();
        verify(userRepository, never()).save(any());
        verifyNoInteractions(subscriptionRepository, subscriptionListTypeRepository);
    }

    private static Stream<Arguments> rejectedUsers() {
        return Stream.of(
            rejection("non-verified role", u -> u.getUser().setRoles(Roles.INTERNAL_ADMIN_CTSC),
                      MigrationSupportWriteService.ROLE_NOT_VERIFIED),
            rejection("missing role", u -> u.getUser().setRoles(null),
                      MigrationSupportWriteService.ROLE_NOT_VERIFIED),
            rejection("SSO provenance", u -> u.getUser().setUserProvenance(UserProvenances.SSO),
                      MigrationSupportWriteService.PROVENANCE_NOT_ALLOWED),
            rejection("THIRD_PARTY provenance", u -> u.getUser().setUserProvenance(UserProvenances.THIRD_PARTY),
                      MigrationSupportWriteService.PROVENANCE_NOT_ALLOWED),
            rejection("missing provenance", u -> u.getUser().setUserProvenance(null),
                      MigrationSupportWriteService.PROVENANCE_NOT_ALLOWED),
            rejection("blank provenance user ID", u -> u.getUser().setProvenanceUserId("  "),
                      MigrationSupportWriteService.PROVENANCE_USER_ID_REQUIRED),
            rejection("missing provenance user ID", u -> u.getUser().setProvenanceUserId(null),
                      MigrationSupportWriteService.PROVENANCE_USER_ID_REQUIRED),
            rejection("missing email", u -> u.getUser().setEmail(null),
                      MigrationSupportWriteService.EMAIL_REQUIRED),
            rejection("blank email", u -> u.getUser().setEmail(" "),
                      MigrationSupportWriteService.EMAIL_REQUIRED),
            rejection("email longer than 254 characters", u -> u.getUser().setEmail(emailOfLength(255)),
                      MigrationSupportWriteService.EMAIL_TOO_LONG),
            rejection("subscription without a search type",
                      u -> u.setSubscriptions(List.of(subscription(null, "1"))),
                      MigrationSupportWriteService.SEARCH_TYPE_REQUIRED),
            rejection("subscription with a blank search value",
                      u -> u.setSubscriptions(List.of(subscription(SearchType.LOCATION_ID, ""))),
                      MigrationSupportWriteService.SEARCH_VALUE_REQUIRED),
            rejection("null subscription", u -> u.setSubscriptions(Arrays.asList((Subscription) null)),
                      MigrationSupportWriteService.SUBSCRIPTION_REQUIRED),
            rejection("missing user", u -> u.setUser(null), MigrationSupportWriteService.USER_REQUIRED)
        );
    }

    private static Arguments rejection(String reason, Consumer<UserWithSubscriptions> change, String error) {
        return Arguments.of(reason, change, error);
    }

    private static String emailOfLength(int length) {
        String domain = "@justice.gov.uk";
        return "a".repeat(length - domain.length()) + domain;
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rejectedUsers")
    void testInvalidUserIsRejectedWithoutTouchingTheDatabase(String reason, Consumer<UserWithSubscriptions> change,
                                                             String expectedError) {
        UserWithSubscriptions request = new UserWithSubscriptions(suppliedUser(), new ArrayList<>(), null);
        change.accept(request);

        MigrationUserUpsertResult result = upsertOne(request, false);

        assertThat(result.getOutcome()).isEqualTo(MigrationUpsertOutcome.REJECTED);
        assertThat(result.getErrors()).contains(expectedError);
        assertThat(result.getErrors()).noneMatch(error -> error.contains(EMAIL) || error.contains(FORENAMES)
            || error.contains(SURNAME));
        assertThat(result.getUserId()).isNull();
        assertThat(result.getSubscriptionsCreated()).isZero();
        assertThat(result.getListTypesAdded()).isZero();
        verifyNoInteractions(userRepository, subscriptionRepository, subscriptionListTypeRepository,
                             migrationSupportRepository, transactionManager);
    }

    @Test
    void testRejectedUserKeepsProvenanceInResult() {
        PiUser user = suppliedUser();
        user.setRoles(Roles.SYSTEM_ADMIN);

        MigrationUserUpsertResult result = upsertOne(request(user), false);

        assertThat(result.getUserProvenance()).isEqualTo(UserProvenances.CFT_IDAM);
        assertThat(result.getProvenanceUserId()).isEqualTo(PROVENANCE_USER_ID);
    }

    @Test
    void testEmailOf254CharactersIsAccepted() {
        givenNoExistingUser();
        PiUser user = suppliedUser();
        user.setUserId(null);
        user.setEmail(emailOfLength(254));

        assertThat(upsertOne(request(user), false).getOutcome()).isEqualTo(MigrationUpsertOutcome.CREATED);
    }

    @Test
    void testOtherVerifiedProvenancesAreAccepted() {
        PiUser aadUser = suppliedUser();
        aadUser.setUserProvenance(UserProvenances.PI_AAD);
        PiUser crimeUser = suppliedUser();
        crimeUser.setUserProvenance(UserProvenances.CRIME_IDAM);
        when(userRepository.findExistingByProvenanceId(eq(PROVENANCE_USER_ID), anyString())).thenReturn(List.of());

        List<MigrationUserUpsertResult> results = migrationSupportWriteService.upsertUsersWithSubscriptions(
            List.of(request(aadUser), request(crimeUser)), false
        );

        assertThat(results).extracting(MigrationUserUpsertResult::getOutcome)
            .containsExactly(MigrationUpsertOutcome.CREATED, MigrationUpsertOutcome.CREATED);
        verify(migrationSupportRepository).acquireTransactionLock("PI_AAD:" + PROVENANCE_USER_ID);
        verify(migrationSupportRepository).acquireTransactionLock("CRIME_IDAM:" + PROVENANCE_USER_ID);
    }

    @Test
    void testMissingSubscriptionsAreAddedAndExistingOnesAreUntouched() {
        PiUser existingUser = existingUser(LATER_DATE, LATER_DATE);
        givenExistingUser(existingUser);

        Subscription existingLocation = subscription(SearchType.LOCATION_ID, "1");
        existingLocation.setId(UUID.randomUUID());
        Subscription existingCase = subscription(SearchType.CASE_NUMBER, "T123");
        existingCase.setId(UUID.randomUUID());
        existingCase.setCaseName("Existing case name");
        when(subscriptionRepository.findByUserId(EXISTING_USER_ID)).thenReturn(List.of(existingLocation, existingCase));

        Subscription sameCaseDifferentName = subscription(SearchType.CASE_NUMBER, "T123");
        sameCaseDifferentName.setCaseName("Different case name");
        Subscription newLocation = subscription(SearchType.LOCATION_ID, "2");
        newLocation.setChannel(null);
        newLocation.setLocationName("Location two");
        newLocation.setCreatedDate(EARLIER_DATE);
        Subscription newCase = subscription(SearchType.CASE_NUMBER, "T456");
        newCase.setChannel(Channel.API_COURTEL);
        newCase.setCaseNumber("T456");
        newCase.setCaseName("New case name");

        UserWithSubscriptions request = new UserWithSubscriptions(suppliedUser(), List.of(
            subscription(SearchType.LOCATION_ID, "1"), sameCaseDifferentName, newLocation,
            subscription(SearchType.LOCATION_ID, "2"), newCase
        ), null);

        MigrationUserUpsertResult result = upsertOne(request, false);

        assertThat(result.getOutcome()).isEqualTo(MigrationUpsertOutcome.UPDATED);
        assertThat(result.getSubscriptionsCreated()).isEqualTo(2);

        ArgumentCaptor<Subscription> savedCaptor = ArgumentCaptor.forClass(Subscription.class);
        verify(subscriptionRepository).findByUserId(EXISTING_USER_ID);
        verify(subscriptionRepository, times(2)).save(savedCaptor.capture());
        // No deletes, updates or any other calls on existing subscriptions
        verifyNoMoreInteractions(subscriptionRepository);

        Subscription savedLocation = savedCaptor.getAllValues().get(0);
        assertThat(savedLocation.getId()).isNull();
        assertThat(savedLocation.getUserId()).isEqualTo(EXISTING_USER_ID);
        assertThat(savedLocation.getSearchType()).isEqualTo(SearchType.LOCATION_ID);
        assertThat(savedLocation.getSearchValue()).isEqualTo("2");
        assertThat(savedLocation.getChannel()).isEqualTo(Channel.EMAIL);
        assertThat(savedLocation.getLocationName()).isEqualTo("Location two");
        assertThat(savedLocation.getCreatedDate()).isEqualTo(EARLIER_DATE);
        assertThat(savedLocation.getLastUpdatedDate()).isEqualTo(EARLIER_DATE);

        Subscription savedCase = savedCaptor.getAllValues().get(1);
        assertThat(savedCase.getSearchValue()).isEqualTo("T456");
        assertThat(savedCase.getChannel()).isEqualTo(Channel.API_COURTEL);
        assertThat(savedCase.getCaseNumber()).isEqualTo("T456");
        assertThat(savedCase.getCaseName()).isEqualTo("New case name");
        assertThat(savedCase.getLastUpdatedDate()).isEqualTo(savedCase.getCreatedDate());

        assertThat(existingCase.getCaseName()).isEqualTo("Existing case name");
    }

    @Test
    void testSubscriptionsAreAddedForCreatedUser() {
        givenNoExistingUser();
        when(userRepository.findByUserId(SUPPLIED_USER_ID)).thenReturn(Optional.empty());
        when(subscriptionRepository.findByUserId(SUPPLIED_USER_ID)).thenReturn(List.of());

        UserWithSubscriptions request = new UserWithSubscriptions(suppliedUser(), List.of(
            subscription(SearchType.LOCATION_ID, "1")
        ), null);

        MigrationUserUpsertResult result = upsertOne(request, false);

        assertThat(result.getOutcome()).isEqualTo(MigrationUpsertOutcome.CREATED);
        assertThat(result.getSubscriptionsCreated()).isEqualTo(1);
        verify(subscriptionRepository).save(any(Subscription.class));
    }

    @Test
    void testListTypesAreMergedAsUnion() {
        givenExistingUser(existingUser(LATER_DATE, LATER_DATE));
        UUID listTypeId = UUID.randomUUID();
        SubscriptionListType existingListType = new SubscriptionListType(
            EXISTING_USER_ID, List.of(LIST_TYPE_A), List.of(ENGLISH)
        );
        existingListType.setId(listTypeId);
        when(subscriptionListTypeRepository.findByUserId(EXISTING_USER_ID)).thenReturn(Optional.of(existingListType));

        UserWithSubscriptions request = new UserWithSubscriptions(suppliedUser(), List.of(), new SubscriptionListType(
            SUPPLIED_USER_ID, List.of(LIST_TYPE_B, LIST_TYPE_A, LIST_TYPE_B), List.of(WELSH)
        ));

        MigrationUserUpsertResult result = upsertOne(request, false);

        assertThat(result.getOutcome()).isEqualTo(MigrationUpsertOutcome.UPDATED);
        assertThat(result.getListTypesAdded()).isEqualTo(2);

        ArgumentCaptor<SubscriptionListType> savedCaptor = ArgumentCaptor.forClass(SubscriptionListType.class);
        verify(subscriptionListTypeRepository).save(savedCaptor.capture());
        verifyNoMoreInteractions(subscriptionListTypeRepository);
        SubscriptionListType saved = savedCaptor.getValue();
        assertThat(saved.getId()).isEqualTo(listTypeId);
        assertThat(saved.getUserId()).isEqualTo(EXISTING_USER_ID);
        assertThat(saved.getListType()).containsExactly(LIST_TYPE_A, LIST_TYPE_B);
        assertThat(saved.getListLanguage()).containsExactly(ENGLISH, WELSH);
    }

    @Test
    void testListTypeRowIsCreatedWhenMissing() {
        givenExistingUser(existingUser(LATER_DATE, LATER_DATE));
        when(subscriptionListTypeRepository.findByUserId(EXISTING_USER_ID)).thenReturn(Optional.empty());

        UserWithSubscriptions request = new UserWithSubscriptions(suppliedUser(), List.of(), new SubscriptionListType(
            SUPPLIED_USER_ID, List.of(LIST_TYPE_A), List.of(ENGLISH)
        ));

        MigrationUserUpsertResult result = upsertOne(request, false);

        assertThat(result.getListTypesAdded()).isEqualTo(2);
        ArgumentCaptor<SubscriptionListType> savedCaptor = ArgumentCaptor.forClass(SubscriptionListType.class);
        verify(subscriptionListTypeRepository).save(savedCaptor.capture());
        SubscriptionListType saved = savedCaptor.getValue();
        assertThat(saved.getId()).isNull();
        assertThat(saved.getUserId()).isEqualTo(EXISTING_USER_ID);
        assertThat(saved.getListType()).containsExactly(LIST_TYPE_A);
        assertThat(saved.getListLanguage()).containsExactly(ENGLISH);
    }

    @Test
    void testListTypesAlreadyPresentAreUnchanged() {
        givenExistingUser(existingUser(LATER_DATE, LATER_DATE));
        when(subscriptionListTypeRepository.findByUserId(EXISTING_USER_ID)).thenReturn(Optional.of(
            new SubscriptionListType(EXISTING_USER_ID, List.of(LIST_TYPE_A, LIST_TYPE_B), List.of(ENGLISH))
        ));

        UserWithSubscriptions request = new UserWithSubscriptions(suppliedUser(), List.of(), new SubscriptionListType(
            SUPPLIED_USER_ID, List.of(LIST_TYPE_A), null
        ));

        MigrationUserUpsertResult result = upsertOne(request, false);

        assertThat(result.getOutcome()).isEqualTo(MigrationUpsertOutcome.UNCHANGED);
        assertThat(result.getListTypesAdded()).isZero();
        verify(subscriptionListTypeRepository, never()).save(any());
    }

    @Test
    void testDryRunRollsBackEveryUser() {
        when(userRepository.findExistingByProvenanceId(anyString(), anyString())).thenReturn(List.of());
        PiUser secondUser = suppliedUser();
        secondUser.setUserId(null);
        secondUser.setProvenanceUserId("second-provenance-user-id");

        List<MigrationUserUpsertResult> results = migrationSupportWriteService.upsertUsersWithSubscriptions(
            List.of(request(suppliedUser()), request(secondUser)), true
        );

        // The outcome is still worked out, but every transaction is marked rollback-only, so nothing is written
        assertThat(results).extracting(MigrationUserUpsertResult::getOutcome)
            .containsExactly(MigrationUpsertOutcome.CREATED, MigrationUpsertOutcome.CREATED);
        assertThat(committedStatuses(2)).allMatch(TransactionStatus::isRollbackOnly);
    }

    @Test
    void testRejectedUserDoesNotAffectOtherUsers() {
        when(userRepository.findExistingByProvenanceId(anyString(), anyString())).thenReturn(List.of());
        PiUser firstUser = suppliedUser();
        firstUser.setUserId(null);
        PiUser invalidUser = suppliedUser();
        invalidUser.setEmail(null);
        PiUser lastUser = suppliedUser();
        lastUser.setUserId(null);
        lastUser.setProvenanceUserId("last-provenance-user-id");

        List<MigrationUserUpsertResult> results = migrationSupportWriteService.upsertUsersWithSubscriptions(
            List.of(request(firstUser), request(invalidUser), request(lastUser)), false
        );

        assertThat(results).extracting(MigrationUserUpsertResult::getOutcome).containsExactly(
            MigrationUpsertOutcome.CREATED, MigrationUpsertOutcome.REJECTED, MigrationUpsertOutcome.CREATED
        );
        verify(migrationSupportRepository, times(2)).insertUser(any(), any(), any(), any(), any(), any(), any(),
                                                                any(), any(), any());
        assertThat(committedStatuses(2)).noneMatch(TransactionStatus::isRollbackOnly);
    }

    @Test
    void testFailedTransactionIsRolledBackWithoutAffectingOtherUsers() {
        when(userRepository.findExistingByProvenanceId(anyString(), anyString())).thenReturn(List.of());
        PiUser failingUser = suppliedUser();
        failingUser.setUserId(null);
        PiUser lastUser = suppliedUser();
        lastUser.setUserId(null);
        lastUser.setProvenanceUserId("last-provenance-user-id");
        lenient().when(migrationSupportRepository.insertUser(any(), any(), eq(PROVENANCE_USER_ID), any(), any(),
                                                             any(), any(), any(), any(), any()))
            .thenThrow(new DataIntegrityViolationException("Failed with " + EMAIL));

        List<MigrationUserUpsertResult> results = migrationSupportWriteService.upsertUsersWithSubscriptions(
            List.of(request(failingUser), request(lastUser)), false
        );

        assertThat(results.get(0).getOutcome()).isEqualTo(MigrationUpsertOutcome.REJECTED);
        assertThat(results.get(0).getErrors()).containsExactly(MigrationSupportWriteService.UNEXPECTED_ERROR);
        assertThat(results.get(1).getOutcome()).isEqualTo(MigrationUpsertOutcome.CREATED);
        verify(transactionManager).rollback(any());
        committedStatuses(1);
    }
}
