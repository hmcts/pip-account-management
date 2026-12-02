package uk.gov.hmcts.reform.pip.account.management.controllers;

import jakarta.validation.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.beanvalidation.MethodValidationInterceptor;
import uk.gov.hmcts.reform.pip.account.management.errorhandling.ExceptionResponse;
import uk.gov.hmcts.reform.pip.account.management.errorhandling.GlobalExceptionHandler;
import uk.gov.hmcts.reform.pip.account.management.model.account.MigrationUpsertOutcome;
import uk.gov.hmcts.reform.pip.account.management.model.account.MigrationUserUpsertResult;
import uk.gov.hmcts.reform.pip.account.management.model.account.PiUser;
import uk.gov.hmcts.reform.pip.account.management.model.account.UserWithSubscriptions;
import uk.gov.hmcts.reform.pip.account.management.service.MigrationSupportService;
import uk.gov.hmcts.reform.pip.account.management.service.MigrationSupportWriteService;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MigrationSupportControllerTest {
    private static final LocalDate FROM = LocalDate.of(2024, 1, 10);
    private static final LocalDate TO = LocalDate.of(2024, 1, 20);

    @Mock
    private MigrationSupportService migrationSupportService;

    @Mock
    private MigrationSupportWriteService migrationSupportWriteService;

    @InjectMocks
    private MigrationSupportController migrationSupportController;

    private static List<UserWithSubscriptions> users(int count) {
        return IntStream.range(0, count)
            .mapToObj(i -> new UserWithSubscriptions(new PiUser(), List.of(), null))
            .toList();
    }

    /**
     * The controller is @Validated, so in the application its method constraints are applied through an AOP proxy.
     * This applies the same validation to the controller under test.
     */
    private MigrationSupportController validatingController() {
        ProxyFactory proxyFactory = new ProxyFactory(migrationSupportController);
        proxyFactory.setProxyTargetClass(true);
        proxyFactory.addAdvice(new MethodValidationInterceptor());
        return (MigrationSupportController) proxyFactory.getProxy();
    }

    @Test
    void testGetAllUsersWithSubscriptionsReturnsOk() {
        List<UserWithSubscriptions> users = List.of(new UserWithSubscriptions(new PiUser(), List.of(), null));
        when(migrationSupportService.getAllUsersWithSubscriptions(FROM, TO)).thenReturn(users);

        ResponseEntity<List<UserWithSubscriptions>> response =
            migrationSupportController.getAllUsersWithSubscriptions(FROM, TO);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isEqualTo(users);
    }

    @Test
    void testUpsertUsersWithSubscriptionsDelegatesToWriteService() {
        List<UserWithSubscriptions> users = users(2);
        List<MigrationUserUpsertResult> results = List.of(new MigrationUserUpsertResult(
            null, "provenance-user-id", UUID.randomUUID(), MigrationUpsertOutcome.CREATED, 1, 2, List.of()
        ));
        when(migrationSupportWriteService.upsertUsersWithSubscriptions(users, false)).thenReturn(results);

        ResponseEntity<List<MigrationUserUpsertResult>> response =
            validatingController().upsertUsersWithSubscriptions(users, false);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isEqualTo(results);
    }

    @Test
    void testUpsertUsersWithSubscriptionsPassesDryRunThrough() {
        List<UserWithSubscriptions> users = users(1);
        when(migrationSupportWriteService.upsertUsersWithSubscriptions(users, true)).thenReturn(List.of());

        validatingController().upsertUsersWithSubscriptions(users, true);

        verify(migrationSupportWriteService).upsertUsersWithSubscriptions(users, true);
    }

    @Test
    void testUpsertUsersWithSubscriptionsAcceptsOneHundredUsers() {
        List<UserWithSubscriptions> users = users(100);
        when(migrationSupportWriteService.upsertUsersWithSubscriptions(anyList(), anyBoolean()))
            .thenReturn(List.of());

        assertThat(validatingController().upsertUsersWithSubscriptions(users, false).getStatusCode())
            .isEqualTo(HttpStatus.OK);
    }

    @Test
    void testUpsertUsersWithSubscriptionsWithNoUsersIsBadRequest() {
        ConstraintViolationException exception = catchThrowableOfType(
            ConstraintViolationException.class,
            () -> validatingController().upsertUsersWithSubscriptions(List.of(), false)
        );

        ResponseEntity<ExceptionResponse> response = new GlobalExceptionHandler().handle(exception);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().getMessage()).contains("size must be between 1 and 100");
        verifyNoInteractions(migrationSupportWriteService);
    }

    @Test
    void testUpsertUsersWithSubscriptionsWithMoreThanOneHundredUsersIsBadRequest() {
        assertThatThrownBy(() -> validatingController().upsertUsersWithSubscriptions(users(101), false))
            .isInstanceOf(ConstraintViolationException.class)
            .hasMessageContaining("size must be between 1 and 100");

        verifyNoInteractions(migrationSupportWriteService);
    }
}
