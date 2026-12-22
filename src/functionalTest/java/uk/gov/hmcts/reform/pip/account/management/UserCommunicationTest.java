package uk.gov.hmcts.reform.pip.account.management;

import com.fasterxml.jackson.core.JsonProcessingException;
import io.restassured.response.Response;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import uk.gov.hmcts.reform.pip.account.management.model.AudienceType;
import uk.gov.hmcts.reform.pip.account.management.model.UserCommunication;
import uk.gov.hmcts.reform.pip.account.management.utils.AccountHelperBase;
import uk.gov.hmcts.reform.pip.model.account.Roles;
import uk.gov.hmcts.reform.pip.model.account.UserProvenances;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.CREATED;
import static org.springframework.http.HttpStatus.FORBIDDEN;
import static org.springframework.http.HttpStatus.NOT_FOUND;
import static org.springframework.http.HttpStatus.OK;

class UserCommunicationTest extends AccountHelperBase {
    private static final String MESSAGE = "E2E Account Management test message";
    private static final String WELSH_MESSAGE = "E2E Account Management test Welsh message";
    private static final String UPDATED_MESSAGE = "E2E Account Management updated test message";
    private static final List<Integer> VENUES = List.of(2, 3);

    private final List<String> createdCommunicationIds = new ArrayList<>();

    private Map<String, String> systemAdminHeaders;
    private Map<String, String> nonSystemAdminHeaders;

    @BeforeAll
    public void startUp() throws JsonProcessingException {
        systemAdminHeaders = new ConcurrentHashMap<>(bearer);
        systemAdminHeaders.put(REQUESTER_ID_HEADER, systemAdminUser.getUserId());

        String adminCtscUserId = getCreatedAccountUserId(
            createAccount(generateEmail(), UUID.randomUUID().toString(), Roles.INTERNAL_ADMIN_CTSC,
                          UserProvenances.SSO, systemAdminUser.getUserId()));

        nonSystemAdminHeaders = new ConcurrentHashMap<>(bearer);
        nonSystemAdminHeaders.put(REQUESTER_ID_HEADER, adminCtscUserId);
    }

    @AfterAll
    public void teardown() {
        createdCommunicationIds.forEach(id -> doDeleteRequest(
            String.format(USER_COMMUNICATION_BY_ID_URL, id), systemAdminHeaders));
    }

    private UserCommunication buildUserCommunication() {
        UserCommunication userCommunication = new UserCommunication();
        userCommunication.setAudienceType(AudienceType.VENUE);
        userCommunication.setVenues(VENUES);
        userCommunication.setMessage(MESSAGE);
        userCommunication.setWelshMessage(WELSH_MESSAGE);
        return userCommunication;
    }

    private String createUserCommunication() throws JsonProcessingException {
        Response response = doPostRequest(USER_COMMUNICATION_URL, systemAdminHeaders,
                                          objectMapper.writeValueAsString(buildUserCommunication()));

        assertThat(response.getStatusCode()).isEqualTo(CREATED.value());

        String id = response.getBody().asString();
        assertThat(id).isNotBlank();
        createdCommunicationIds.add(id);
        return id;
    }

    private UserCommunication getUserCommunication(String id) {
        Response response = doGetRequest(String.format(USER_COMMUNICATION_BY_ID_URL, id), systemAdminHeaders);
        assertThat(response.getStatusCode()).isEqualTo(OK.value());
        return response.getBody().as(UserCommunication.class);
    }

    @Test
    void shouldBeAbleToCreateAndGetAUserCommunication() throws Exception {
        String id = createUserCommunication();

        UserCommunication retrieved = getUserCommunication(id);

        assertThat(retrieved.getId()).isEqualTo(UUID.fromString(id));
        assertThat(retrieved.getAudienceType()).isEqualTo(AudienceType.VENUE);
        assertThat(retrieved.getVenues()).isEqualTo(VENUES);
        assertThat(retrieved.getMessage()).isEqualTo(MESSAGE);
        assertThat(retrieved.getWelshMessage()).isEqualTo(WELSH_MESSAGE);
    }

    @Test
    void shouldBeAbleToGetAllUserCommunications() throws Exception {
        String firstId = createUserCommunication();
        String secondId = createUserCommunication();

        Response response = doGetRequest(USER_COMMUNICATION_URL, systemAdminHeaders);

        assertThat(response.getStatusCode()).isEqualTo(OK.value());
        UserCommunication[] retrieved = response.getBody().as(UserCommunication[].class);

        assertThat(retrieved).anyMatch(c -> c.getId().toString().equals(firstId));
        assertThat(retrieved).anyMatch(c -> c.getId().toString().equals(secondId));
    }

    @Test
    void shouldBeAbleToUpdateAUserCommunication() throws Exception {
        String id = createUserCommunication();

        UserCommunication updated = buildUserCommunication();
        updated.setId(UUID.fromString(id));
        updated.setVenues(List.of(2));
        updated.setMessage(UPDATED_MESSAGE);

        Response updateResponse = doPutRequestWithBody(String.format(USER_COMMUNICATION_BY_ID_URL, id),
                                                       systemAdminHeaders,
                                                       objectMapper.writeValueAsString(updated));

        assertThat(updateResponse.getStatusCode()).isEqualTo(OK.value());
        assertThat(updateResponse.getBody().asString())
            .isEqualTo(String.format("User communication with ID %s successfully updated", id));

        UserCommunication retrieved = getUserCommunication(id);

        assertThat(retrieved.getId()).isEqualTo(UUID.fromString(id));
        assertThat(retrieved.getVenues()).isEqualTo(List.of(2));
        assertThat(retrieved.getMessage()).isEqualTo(UPDATED_MESSAGE);
    }

    @Test
    void shouldBeAbleToDeleteAUserCommunication() throws Exception {
        String id = createUserCommunication();

        Response deleteResponse = doDeleteRequest(String.format(USER_COMMUNICATION_BY_ID_URL, id),
                                                  systemAdminHeaders);

        assertThat(deleteResponse.getStatusCode()).isEqualTo(OK.value());
        assertThat(deleteResponse.getBody().asString())
            .isEqualTo(String.format("User communication with ID %s successfully deleted", id));

        Response getResponse = doGetRequest(String.format(USER_COMMUNICATION_BY_ID_URL, id), systemAdminHeaders);
        assertThat(getResponse.getStatusCode()).isEqualTo(NOT_FOUND.value());
    }

    @Test
    void shouldReturnBadRequestWhenCreatingUserCommunicationWithMessageTooLong() throws Exception {
        UserCommunication userCommunication = buildUserCommunication();
        userCommunication.setMessage("a".repeat(501));

        Response response = doPostRequest(USER_COMMUNICATION_URL, systemAdminHeaders,
                                          objectMapper.writeValueAsString(userCommunication));

        assertThat(response.getStatusCode()).isEqualTo(BAD_REQUEST.value());
    }

    @Test
    void shouldReturnNotFoundWhenGettingNonExistentUserCommunication() {
        Response response = doGetRequest(String.format(USER_COMMUNICATION_BY_ID_URL, UUID.randomUUID()),
                                         systemAdminHeaders);

        assertThat(response.getStatusCode()).isEqualTo(NOT_FOUND.value());
    }

    @Test
    void shouldReturnNotFoundWhenUpdatingNonExistentUserCommunication() throws Exception {
        Response response = doPutRequestWithBody(String.format(USER_COMMUNICATION_BY_ID_URL, UUID.randomUUID()),
                                                 systemAdminHeaders,
                                                 objectMapper.writeValueAsString(buildUserCommunication()));

        assertThat(response.getStatusCode()).isEqualTo(NOT_FOUND.value());
    }

    @Test
    void shouldReturnNotFoundWhenDeletingNonExistentUserCommunication() {
        Response response = doDeleteRequest(String.format(USER_COMMUNICATION_BY_ID_URL, UUID.randomUUID()),
                                            systemAdminHeaders);

        assertThat(response.getStatusCode()).isEqualTo(NOT_FOUND.value());
    }

    @Test
    void shouldReturnForbiddenWhenNonSystemAdminCreatesUserCommunication() throws Exception {
        Response response = doPostRequest(USER_COMMUNICATION_URL, nonSystemAdminHeaders,
                                          objectMapper.writeValueAsString(buildUserCommunication()));

        assertThat(response.getStatusCode()).isEqualTo(FORBIDDEN.value());
    }

    @Test
    void shouldReturnForbiddenWhenNonSystemAdminGetsUserCommunication() throws Exception {
        String id = createUserCommunication();

        Response response = doGetRequest(String.format(USER_COMMUNICATION_BY_ID_URL, id), nonSystemAdminHeaders);

        assertThat(response.getStatusCode()).isEqualTo(FORBIDDEN.value());
    }

    @Test
    void shouldReturnForbiddenAndNotChangeUserCommunicationWhenNonSystemAdminUpdatesIt() throws Exception {
        String id = createUserCommunication();

        UserCommunication updated = buildUserCommunication();
        updated.setId(UUID.fromString(id));
        updated.setMessage(UPDATED_MESSAGE);

        Response response = doPutRequestWithBody(String.format(USER_COMMUNICATION_BY_ID_URL, id),
                                                 nonSystemAdminHeaders,
                                                 objectMapper.writeValueAsString(updated));

        assertThat(response.getStatusCode()).isEqualTo(FORBIDDEN.value());
        assertThat(getUserCommunication(id).getMessage()).isEqualTo(MESSAGE);
    }

    @Test
    void shouldReturnForbiddenAndNotDeleteUserCommunicationWhenNonSystemAdminDeletesIt() throws Exception {
        String id = createUserCommunication();

        Response response = doDeleteRequest(String.format(USER_COMMUNICATION_BY_ID_URL, id), nonSystemAdminHeaders);

        assertThat(response.getStatusCode()).isEqualTo(FORBIDDEN.value());
        assertThat(getUserCommunication(id).getId()).isEqualTo(UUID.fromString(id));
    }
}
