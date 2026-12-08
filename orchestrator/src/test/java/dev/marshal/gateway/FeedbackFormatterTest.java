package dev.marshal.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class FeedbackFormatterTest {

    @Test
    void deepestCauseComesFirstSoItSurvivesClipping() {
        String trace = "java.lang.IllegalStateException: Failed to load ApplicationContext\n"
                + "Caused by: org.springframework.beans.factory.BeanCreationException: x\n"
                + "Caused by: org.postgresql.util.PSQLException: FATAL: remaining connection slots are reserved\n";
        String msg = FeedbackFormatter.clip(
                FeedbackFormatter.withRootCause("Failed to load ApplicationContext for [" + "x".repeat(800), trace));
        assertThat(msg)
                .startsWith(
                        "root cause: org.postgresql.util.PSQLException: FATAL: remaining connection slots are reserved");
    }
}
