package uk.gov.hmcts.reform.pip.account.management.utils;

import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import uk.gov.hmcts.reform.pip.account.management.database.ApiOauthConfigurationRepository;
import uk.gov.hmcts.reform.pip.account.management.database.ApiSubscriptionRepository;
import uk.gov.hmcts.reform.pip.account.management.database.ApiUserRepository;
import uk.gov.hmcts.reform.pip.account.management.database.AuditRepository;
import uk.gov.hmcts.reform.pip.account.management.database.MediaApplicationRepository;
import uk.gov.hmcts.reform.pip.account.management.database.MigrationSupportRepository;
import uk.gov.hmcts.reform.pip.account.management.database.SubscriptionListTypeRepository;
import uk.gov.hmcts.reform.pip.account.management.database.SubscriptionRepository;
import uk.gov.hmcts.reform.pip.account.management.database.UserArchivedRepository;
import uk.gov.hmcts.reform.pip.account.management.database.UserRepository;

@ActiveProfiles(profiles = "integration-basic", inheritProfiles = false)
public class IntegrationBasicTestBase extends IntegrationTestBase {
    @MockitoBean
    protected UserRepository userRepository;

    @MockitoBean
    protected UserArchivedRepository userArchivedRepository;

    @MockitoBean
    protected MediaApplicationRepository mediaApplicationRepository;

    @MockitoBean
    protected SubscriptionRepository subscriptionRepository;

    @MockitoBean
    protected SubscriptionListTypeRepository subscriptionListTypeRepository;

    @MockitoBean
    protected ApiUserRepository apiUserRepository;

    @MockitoBean
    protected ApiSubscriptionRepository apiSubscriptionRepository;

    @MockitoBean
    protected ApiOauthConfigurationRepository apiOauthConfigurationRepository;

    @MockitoBean
    protected AuditRepository auditRepository;

    @MockitoBean
    protected MigrationSupportRepository migrationSupportRepository;

    // The integration-basic profile excludes the datasource and JPA auto-configuration, so there is no transaction
    // manager for MigrationSupportWriteService to use
    @MockitoBean
    protected PlatformTransactionManager transactionManager;
}
