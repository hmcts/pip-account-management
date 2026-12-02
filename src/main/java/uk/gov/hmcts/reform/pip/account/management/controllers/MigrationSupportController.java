package uk.gov.hmcts.reform.pip.account.management.controllers;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import uk.gov.hmcts.reform.pip.account.management.model.account.MigrationUserUpsertResult;
import uk.gov.hmcts.reform.pip.account.management.model.account.UserWithSubscriptions;
import uk.gov.hmcts.reform.pip.account.management.service.MigrationSupportService;
import uk.gov.hmcts.reform.pip.account.management.service.MigrationSupportWriteService;
import uk.gov.hmcts.reform.pip.model.authentication.roles.IsAdmin;

import java.time.LocalDate;
import java.util.List;

@RestController
@Tag(name = "Account Management Migration Support API")
@RequestMapping("/migration-support")
@ApiResponse(responseCode = "401", description = "Invalid access credential")
@ApiResponse(responseCode = "403", description = "User has not been authorized")
@IsAdmin
@SecurityRequirement(name = "bearerAuth")
@Validated
@AllArgsConstructor
@ConditionalOnProperty(prefix = "migrationSupport", name = "enableApi", havingValue = "true")
public class MigrationSupportController {

    private static final String OK_CODE = "200";
    private static final String BAD_REQUEST_CODE = "400";
    private static final int MAX_UPSERT_USERS = 100;

    private final MigrationSupportService migrationSupportService;
    private final MigrationSupportWriteService migrationSupportWriteService;

    @ApiResponse(responseCode = OK_CODE, description = "List of users with their subscriptions")
    @ApiResponse(responseCode = BAD_REQUEST_CODE,
        description = "Invalid date supplied, or lastSignedInDateFrom is after lastSignedInDateTo")
    @Operation(summary = "Get all users with their subscriptions, optionally filtered by last signed in date "
        + "(inclusive). Users without a last signed in date are filtered on their created date.")
    @GetMapping("/account")
    public ResponseEntity<List<UserWithSubscriptions>> getAllUsersWithSubscriptions(
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate lastSignedInDateFrom,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate lastSignedInDateTo) {
        return ResponseEntity.ok(
            migrationSupportService.getAllUsersWithSubscriptions(lastSignedInDateFrom, lastSignedInDateTo)
        );
    }

    @ApiResponse(responseCode = OK_CODE, description = "The outcome for each user, in request order")
    @ApiResponse(responseCode = BAD_REQUEST_CODE,
        description = "Malformed request body, or fewer than 1 or more than 100 users supplied")
    @Operation(summary = "Create or update up to 100 users, in the same shape as GET /migration-support/account. "
        + "Each user is processed in its own transaction. Missing users are created, keeping the supplied user ID "
        + "if it is free. For existing users, only the last signed in and last verified dates are moved forward. "
        + "Subscriptions and list types are only ever added, never replaced or removed. "
        + "With dryRun=true, every user is processed then rolled back, so nothing is written.")
    @PostMapping("/account")
    public ResponseEntity<List<MigrationUserUpsertResult>> upsertUsersWithSubscriptions(
        @RequestBody @Size(min = 1, max = MAX_UPSERT_USERS) List<UserWithSubscriptions> users,
        @RequestParam(defaultValue = "false") boolean dryRun) {
        return ResponseEntity.ok(migrationSupportWriteService.upsertUsersWithSubscriptions(users, dryRun));
    }
}
