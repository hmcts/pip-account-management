package uk.gov.hmcts.reform.pip.account.management.controllers;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.zonky.test.db.AutoConfigureEmbeddedDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import uk.gov.hmcts.reform.pip.account.management.database.SubscriptionListTypeRepository;
import uk.gov.hmcts.reform.pip.account.management.database.SubscriptionRepository;
import uk.gov.hmcts.reform.pip.account.management.database.UserRepository;
import uk.gov.hmcts.reform.pip.account.management.model.account.MigrationUpsertOutcome;
import uk.gov.hmcts.reform.pip.account.management.model.account.MigrationUserUpsertResult;
import uk.gov.hmcts.reform.pip.account.management.model.account.PiUser;
import uk.gov.hmcts.reform.pip.account.management.model.subscription.Subscription;
import uk.gov.hmcts.reform.pip.account.management.model.subscription.SubscriptionListType;
import uk.gov.hmcts.reform.pip.account.management.utils.IntegrationTestBase;
import uk.gov.hmcts.reform.pip.model.account.Roles;
import uk.gov.hmcts.reform.pip.model.account.UserProvenances;
import uk.gov.hmcts.reform.pip.model.subscription.Channel;
import uk.gov.hmcts.reform.pip.model.subscription.SearchType;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@AutoConfigureEmbeddedDatabase(type = AutoConfigureEmbeddedDatabase.DatabaseType.POSTGRES)
@WithMockUser(username = "admin", authorities = {"APPROLE_api.request.admin"})
class MigrationSupportUpsertApiTest extends IntegrationTestBase {
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private static final String ACCOUNT_URL = "/migration-support/account";
    private static final String DRY_RUN_PARAM = "dryRun";
    private static final String ADMIN_ROLE = "APPROLE_api.request.admin";
    private static final String UNAUTHORIZED_ROLE = "APPROLE_unknown.authorized";
    private static final String UNAUTHORIZED_USERNAME = "unauthorized_isAuthorized";

    private static final String CREATED_DATE = "2021-02-03T04:05:06Z";
    private static final String LAST_VERIFIED_DATE = "2022-03-04T05:06:07Z";
    private static final String LAST_SIGNED_IN_DATE = "2023-04-05T06:07:08Z";
    private static final String LATER_SIGNED_IN_DATE = "2024-05-06T07:08:09Z";

    private static final String LOCATION_ID = "9";
    private static final String CASE_NUMBER = "T485913";
    private static final String LIST_TYPE = "CIVIL_DAILY_CAUSE_LIST";
    private static final String LIST_LANGUAGE = "ENGLISH";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private SubscriptionRepository subscriptionRepository;

    @Autowired
    private SubscriptionListTypeRepository subscriptionListTypeRepository;

    private final List<String> provenanceUserIds = new ArrayList<>();

    @BeforeAll
    static void startup() {
        OBJECT_MAPPER.findAndRegisterModules();
    }

    @AfterEach
    void tearDown() {
        provenanceUserIds.forEach(provenanceUserId ->
            userRepository.findExistingByProvenanceId(provenanceUserId, UserProvenances.PI_AAD.name())
                .forEach(user -> {
                    subscriptionRepository.deleteAllByUserId(user.getUserId());
                    subscriptionListTypeRepository.deleteByUserId(user.getUserId());
                    userRepository.delete(user);
                })
        );
    }

    private String newProvenanceUserId() {
        String provenanceUserId = UUID.randomUUID().toString();
        provenanceUserIds.add(provenanceUserId);
        return provenanceUserId;
    }

    /**
     * A user in the same shape as GET /migration-support/account returns.
     */
    private static ObjectNode userJson(UUID userId, String provenanceUserId) {
        ObjectNode user = OBJECT_MAPPER.createObjectNode();
        if (userId != null) {
            user.put("userId", userId.toString());
        }
        user.put("userProvenance", UserProvenances.PI_AAD.name());
        user.put("provenanceUserId", provenanceUserId);
        user.put("email", "migration-upsert-" + provenanceUserId + "@justice.gov.uk");
        user.put("roles", Roles.VERIFIED.name());
        user.put("forenames", "Migration");
        user.put("surname", "Upsert");
        user.put("createdDate", CREATED_DATE);
        user.put("lastVerifiedDate", LAST_VERIFIED_DATE);
        user.put("lastSignedInDate", LAST_SIGNED_IN_DATE);

        ArrayNode subscriptions = user.putArray("subscriptions");
        subscriptions.addObject()
            .put("channel", Channel.EMAIL.name())
            .put("searchType", SearchType.LOCATION_ID.name())
            .put("searchValue", LOCATION_ID)
            .put("locationName", "Location name");
        subscriptions.addObject()
            .put("searchType", SearchType.CASE_NUMBER.name())
            .put("searchValue", CASE_NUMBER)
            .put("caseNumber", CASE_NUMBER)
            .put("caseName", "Case name");

        ObjectNode listType = user.putObject("subscriptionListType");
        listType.putArray("listType").add(LIST_TYPE);
        listType.putArray("listLanguage").add(LIST_LANGUAGE);
        return user;
    }

    private static String body(JsonNode... users) {
        ArrayNode array = OBJECT_MAPPER.createArrayNode();
        for (JsonNode user : users) {
            array.add(user);
        }
        return array.toString();
    }

    private static MockHttpServletRequestBuilder upsertRequest(String body) {
        return post(ACCOUNT_URL).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private List<MigrationUserUpsertResult> upsert(MockHttpServletRequestBuilder request) throws Exception {
        MvcResult result = mockMvc.perform(request).andExpect(status().isOk()).andReturn();
        return OBJECT_MAPPER.readValue(result.getResponse().getContentAsString(), new TypeReference<>() {});
    }

    private List<MigrationUserUpsertResult> upsert(String body) throws Exception {
        return upsert(upsertRequest(body));
    }

    private List<PiUser> usersWithProvenanceUserId(String provenanceUserId) {
        return userRepository.findExistingByProvenanceId(provenanceUserId, UserProvenances.PI_AAD.name());
    }

    @Test
    void testMediaUserIsCreatedWithoutRequesterIdAndStoredAsSent() throws Exception {
        UUID userId = UUID.randomUUID();
        String provenanceUserId = newProvenanceUserId();

        // No x-requester-id header is sent
        List<MigrationUserUpsertResult> results = upsert(body(userJson(userId, provenanceUserId)));

        assertThat(results).hasSize(1);
        MigrationUserUpsertResult result = results.getFirst();
        assertThat(result.getOutcome()).isEqualTo(MigrationUpsertOutcome.CREATED);
        assertThat(result.getUserId()).isEqualTo(userId);
        assertThat(result.getUserProvenance()).isEqualTo(UserProvenances.PI_AAD);
        assertThat(result.getProvenanceUserId()).isEqualTo(provenanceUserId);
        assertThat(result.getSubscriptionsCreated()).isEqualTo(2);
        assertThat(result.getListTypesAdded()).isEqualTo(2);
        assertThat(result.getErrors()).isEmpty();

        PiUser stored = userRepository.findByUserId(userId).orElseThrow();
        assertThat(stored.getProvenanceUserId()).isEqualTo(provenanceUserId);
        assertThat(stored.getUserProvenance()).isEqualTo(UserProvenances.PI_AAD);
        assertThat(stored.getRoles()).isEqualTo(Roles.VERIFIED);
        assertThat(stored.getEmail()).isEqualTo("migration-upsert-" + provenanceUserId + "@justice.gov.uk");
        assertThat(stored.getForenames()).isEqualTo("Migration");
        assertThat(stored.getSurname()).isEqualTo("Upsert");
        assertThat(stored.getCreatedDate()).isEqualTo(LocalDateTime.of(2021, 2, 3, 4, 5, 6));
        assertThat(stored.getLastVerifiedDate()).isEqualTo(LocalDateTime.of(2022, 3, 4, 5, 6, 7));
        assertThat(stored.getLastSignedInDate()).isEqualTo(LocalDateTime.of(2023, 4, 5, 6, 7, 8));

        List<Subscription> subscriptions = subscriptionRepository.findByUserId(userId);
        assertThat(subscriptions)
            .extracting(Subscription::getSearchType, Subscription::getSearchValue, Subscription::getChannel)
            .containsExactlyInAnyOrder(
                tuple(SearchType.LOCATION_ID, LOCATION_ID, Channel.EMAIL),
                tuple(SearchType.CASE_NUMBER, CASE_NUMBER, Channel.EMAIL)
            );
        assertThat(subscriptions).allSatisfy(subscription -> {
            assertThat(subscription.getCreatedDate()).isNotNull();
            assertThat(subscription.getLastUpdatedDate()).isEqualTo(subscription.getCreatedDate());
        });

        SubscriptionListType listType = subscriptionListTypeRepository.findByUserId(userId).orElseThrow();
        assertThat(listType.getListType()).containsExactly(LIST_TYPE);
        assertThat(listType.getListLanguage()).containsExactly(LIST_LANGUAGE);
    }

    @Test
    void testGetReturnsWhatWasWritten() throws Exception {
        UUID userId = UUID.randomUUID();
        String provenanceUserId = newProvenanceUserId();
        upsert(body(userJson(userId, provenanceUserId)));

        MvcResult result = mockMvc.perform(get(ACCOUNT_URL)).andExpect(status().isOk()).andReturn();

        JsonNode written = null;
        for (JsonNode node : OBJECT_MAPPER.readTree(result.getResponse().getContentAsString())) {
            if (userId.toString().equals(node.get("userId").asText())) {
                written = node;
            }
        }
        assertThat(written).isNotNull();
        assertThat(written.get("provenanceUserId").asText()).isEqualTo(provenanceUserId);
        assertThat(written.get("userProvenance").asText()).isEqualTo("PI_AAD");
        assertThat(written.get("roles").asText()).isEqualTo("VERIFIED");
        assertThat(written.get("createdDate").asText()).isEqualTo(CREATED_DATE);
        assertThat(written.get("lastVerifiedDate").asText()).isEqualTo(LAST_VERIFIED_DATE);
        assertThat(written.get("lastSignedInDate").asText()).isEqualTo(LAST_SIGNED_IN_DATE);
        assertThat(written.get("subscriptions")).hasSize(2);
        assertThat(written.get("subscriptionListType").get("listType").get(0).asText()).isEqualTo(LIST_TYPE);
        assertThat(written.get("subscriptionListType").get("listLanguage").get(0).asText()).isEqualTo(LIST_LANGUAGE);
    }

    @Test
    void testSameBatchTwiceIsUnchangedAndAddsNoRows() throws Exception {
        String firstProvenanceUserId = newProvenanceUserId();
        String secondProvenanceUserId = newProvenanceUserId();
        // The second user has no names, as IDAM users may not
        ObjectNode userWithoutNames = userJson(null, secondProvenanceUserId);
        userWithoutNames.remove(List.of("forenames", "surname"));
        String batch = body(userJson(UUID.randomUUID(), firstProvenanceUserId), userWithoutNames);

        List<MigrationUserUpsertResult> firstResults = upsert(batch);
        List<MigrationUserUpsertResult> secondResults = upsert(batch);

        assertThat(firstResults).extracting(MigrationUserUpsertResult::getOutcome)
            .containsExactly(MigrationUpsertOutcome.CREATED, MigrationUpsertOutcome.CREATED);
        assertThat(secondResults).extracting(MigrationUserUpsertResult::getOutcome)
            .containsExactly(MigrationUpsertOutcome.UNCHANGED, MigrationUpsertOutcome.UNCHANGED);
        assertThat(secondResults).extracting(MigrationUserUpsertResult::getUserId)
            .containsExactlyElementsOf(firstResults.stream().map(MigrationUserUpsertResult::getUserId).toList());
        assertThat(secondResults).allSatisfy(result -> {
            assertThat(result.getSubscriptionsCreated()).isZero();
            assertThat(result.getListTypesAdded()).isZero();
        });

        assertThat(usersWithProvenanceUserId(secondProvenanceUserId).getFirst().getForenames()).isNull();
        for (String provenanceUserId : List.of(firstProvenanceUserId, secondProvenanceUserId)) {
            List<PiUser> users = usersWithProvenanceUserId(provenanceUserId);
            assertThat(users).hasSize(1);
            assertThat(subscriptionRepository.findByUserId(users.getFirst().getUserId())).hasSize(2);
            assertThat(subscriptionListTypeRepository.findByUserIdIn(List.of(users.getFirst().getUserId())))
                .hasSize(1);
        }
    }

    @Test
    void testExistingUserIsUpdatedWithLaterSignInDateOnly() throws Exception {
        UUID userId = UUID.randomUUID();
        String provenanceUserId = newProvenanceUserId();
        upsert(body(userJson(userId, provenanceUserId)));

        ObjectNode changedUser = userJson(UUID.randomUUID(), provenanceUserId);
        changedUser.put("email", "changed-" + provenanceUserId + "@justice.gov.uk");
        changedUser.put("forenames", "Changed");
        changedUser.put("lastSignedInDate", LATER_SIGNED_IN_DATE);
        changedUser.put("lastVerifiedDate", "2020-01-01T00:00:00Z");

        MigrationUserUpsertResult result = upsert(body(changedUser)).getFirst();

        assertThat(result.getOutcome()).isEqualTo(MigrationUpsertOutcome.UPDATED);
        assertThat(result.getUserId()).isEqualTo(userId);
        PiUser stored = userRepository.findByUserId(userId).orElseThrow();
        assertThat(stored.getLastSignedInDate()).isEqualTo(LocalDateTime.of(2024, 5, 6, 7, 8, 9));
        assertThat(stored.getLastVerifiedDate()).isEqualTo(LocalDateTime.of(2022, 3, 4, 5, 6, 7));
        assertThat(stored.getEmail()).isEqualTo("migration-upsert-" + provenanceUserId + "@justice.gov.uk");
        assertThat(stored.getForenames()).isEqualTo("Migration");
        assertThat(usersWithProvenanceUserId(provenanceUserId)).hasSize(1);
    }

    @Test
    void testDryRunWritesNothing() throws Exception {
        UUID userId = UUID.randomUUID();
        String provenanceUserId = newProvenanceUserId();

        List<MigrationUserUpsertResult> dryRunResults = upsert(
            upsertRequest(body(userJson(userId, provenanceUserId))).queryParam(DRY_RUN_PARAM, "true")
        );

        assertThat(dryRunResults.getFirst().getOutcome()).isEqualTo(MigrationUpsertOutcome.CREATED);
        assertThat(dryRunResults.getFirst().getSubscriptionsCreated()).isEqualTo(2);
        assertThat(usersWithProvenanceUserId(provenanceUserId)).isEmpty();
        assertThat(userRepository.findByUserId(userId)).isEmpty();
        assertThat(subscriptionRepository.findByUserId(userId)).isEmpty();
        assertThat(subscriptionListTypeRepository.findByUserId(userId)).isEmpty();

        upsert(body(userJson(userId, provenanceUserId)));
        ObjectNode laterUser = userJson(userId, provenanceUserId);
        laterUser.put("lastSignedInDate", LATER_SIGNED_IN_DATE);
        laterUser.withArray("subscriptions").addObject()
            .put("searchType", SearchType.LOCATION_ID.name())
            .put("searchValue", "10");

        MigrationUserUpsertResult updateResult = upsert(
            upsertRequest(body(laterUser)).queryParam(DRY_RUN_PARAM, "true")
        ).getFirst();

        assertThat(updateResult.getOutcome()).isEqualTo(MigrationUpsertOutcome.UPDATED);
        assertThat(updateResult.getSubscriptionsCreated()).isEqualTo(1);
        assertThat(userRepository.findByUserId(userId).orElseThrow().getLastSignedInDate())
            .isEqualTo(LocalDateTime.of(2023, 4, 5, 6, 7, 8));
        assertThat(subscriptionRepository.findByUserId(userId)).hasSize(2);
    }

    @Test
    void testParallelRequestsForOneIdentityLeaveOneUser() throws Exception {
        String provenanceUserId = newProvenanceUserId();
        // No user ID is supplied, so without serialisation each request would create its own user
        String batch = body(userJson(null, provenanceUserId));
        int requestCount = 6;
        ExecutorService executor = Executors.newFixedThreadPool(requestCount);
        CountDownLatch start = new CountDownLatch(1);

        try {
            List<Future<List<MigrationUserUpsertResult>>> futures = new ArrayList<>();
            for (int i = 0; i < requestCount; i++) {
                futures.add(executor.submit(() -> {
                    start.await();
                    // The mock user is only set on the test thread, so it is supplied on each request
                    return upsert(upsertRequest(batch)
                                      .with(user("admin").authorities(new SimpleGrantedAuthority(ADMIN_ROLE))));
                }));
            }
            start.countDown();

            List<MigrationUpsertOutcome> outcomes = new ArrayList<>();
            for (Future<List<MigrationUserUpsertResult>> future : futures) {
                outcomes.add(future.get(60, TimeUnit.SECONDS).getFirst().getOutcome());
            }

            assertThat(outcomes).containsOnlyOnce(MigrationUpsertOutcome.CREATED);
            assertThat(outcomes).filteredOn(outcome -> outcome == MigrationUpsertOutcome.UNCHANGED)
                .hasSize(requestCount - 1);
        } finally {
            executor.shutdownNow();
        }

        List<PiUser> users = usersWithProvenanceUserId(provenanceUserId);
        assertThat(users).hasSize(1);
        assertThat(subscriptionRepository.findByUserId(users.getFirst().getUserId())).hasSize(2);
    }

    @Test
    void testInvalidUserIsRejectedWithoutAffectingOthers() throws Exception {
        String validProvenanceUserId = newProvenanceUserId();
        String rejectedProvenanceUserId = newProvenanceUserId();
        ObjectNode ssoUser = userJson(null, rejectedProvenanceUserId);
        ssoUser.put("userProvenance", UserProvenances.SSO.name());

        List<MigrationUserUpsertResult> results = upsert(body(ssoUser, userJson(null, validProvenanceUserId)));

        assertThat(results).extracting(MigrationUserUpsertResult::getOutcome)
            .containsExactly(MigrationUpsertOutcome.REJECTED, MigrationUpsertOutcome.CREATED);
        assertThat(results.getFirst().getErrors())
            .containsExactly("userProvenance must be PI_AAD, CFT_IDAM or CRIME_IDAM");
        assertThat(userRepository.findExistingByProvenanceId(rejectedProvenanceUserId, UserProvenances.SSO.name()))
            .isEmpty();
        assertThat(usersWithProvenanceUserId(validProvenanceUserId)).hasSize(1);
    }

    @Test
    void testEmptyBatchIsBadRequest() throws Exception {
        mockMvc.perform(upsertRequest("[]")).andExpect(status().isBadRequest());
    }

    @Test
    void testMoreThanOneHundredUsersIsBadRequest() throws Exception {
        JsonNode[] users = new JsonNode[101];
        for (int i = 0; i < users.length; i++) {
            users[i] = userJson(null, "not-created-" + i);
        }

        mockMvc.perform(upsertRequest(body(users))).andExpect(status().isBadRequest());

        assertThat(usersWithProvenanceUserId("not-created-0")).isEmpty();
    }

    @Test
    void testMalformedBodyIsBadRequest() throws Exception {
        mockMvc.perform(upsertRequest("[{\"userProvenance\": ")).andExpect(status().isBadRequest());
        mockMvc.perform(upsertRequest("{}")).andExpect(status().isBadRequest());
        mockMvc.perform(upsertRequest("[{\"userProvenance\": \"NOT_A_PROVENANCE\"}]"))
            .andExpect(status().isBadRequest());
    }

    @Test
    void testInvalidDryRunIsBadRequest() throws Exception {
        mockMvc.perform(upsertRequest(body(userJson(null, newProvenanceUserId()))).queryParam(DRY_RUN_PARAM, "maybe"))
            .andExpect(status().isBadRequest());
    }

    @Test
    @WithMockUser(username = UNAUTHORIZED_USERNAME, authorities = {UNAUTHORIZED_ROLE})
    void testUnauthorisedUpsertReturnsForbidden() throws Exception {
        String provenanceUserId = newProvenanceUserId();

        mockMvc.perform(upsertRequest(body(userJson(null, provenanceUserId)))).andExpect(status().isForbidden());

        assertThat(usersWithProvenanceUserId(provenanceUserId)).isEmpty();
    }
}
