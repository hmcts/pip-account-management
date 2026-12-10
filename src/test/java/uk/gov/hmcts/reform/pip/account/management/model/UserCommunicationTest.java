package uk.gov.hmcts.reform.pip.account.management.model;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class UserCommunicationTest {
    private static Validator validator;

    @BeforeAll
    static void setUp() {
        try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
            validator = factory.getValidator();
        }
    }

    @Test
    void testMessageTooLong() {
        UserCommunication userCommunication = new UserCommunication();
        userCommunication.setMessage("a".repeat(501));
        userCommunication.setWelshMessage("Test");

        Set<ConstraintViolation<UserCommunication>> violations = validator.validate(userCommunication);

        assertThat(violations).hasSize(1);
        assertThat(violations.iterator().next().getMessage())
            .isEqualTo("Message must be less than 500 characters");
    }

    @Test
    void testWelshMessageTooLong() {
        UserCommunication userCommunication = new UserCommunication();
        userCommunication.setMessage("Test");
        userCommunication.setWelshMessage("a".repeat(501));

        Set<ConstraintViolation<UserCommunication>> violations = validator.validate(userCommunication);

        assertThat(violations).hasSize(1);
        assertThat(violations.iterator().next().getMessage())
            .isEqualTo("Welsh message must be less than 500 characters");
    }

    @Test
    void testMessagesAtLimit() {
        UserCommunication userCommunication = new UserCommunication();
        userCommunication.setMessage("a".repeat(500));
        userCommunication.setWelshMessage("a".repeat(500));

        Set<ConstraintViolation<UserCommunication>> violations = validator.validate(userCommunication);

        assertThat(violations).isEmpty();
    }
}
