package app.shortlink.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AliasPolicyTest {

    private final AliasPolicy policy = new AliasPolicy();

    @ParameterizedTest
    @ValueSource(strings = {"abc", "My_Link-1", "abcdefghijklmnopqrstuvwxyz012345", "API1"})
    void acceptsValidAliases(String alias) {
        assertThat(policy.validate(alias)).isEqualTo(alias);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "ab", "abcdefghijklmnopqrstuvwxyz0123456", "a b!", "a/b", "ünï", "abc."})
    void refusesBadFormat(String alias) {
        assertThatThrownBy(() -> policy.validate(alias)).isInstanceOf(InvalidInputException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"api", "admin", "actuator", "health", "static", "assets", "ADMIN", "Health"})
    void refusesReservedWordsInAnyCase(String alias) {
        assertThatThrownBy(() -> policy.validate(alias))
                .isInstanceOf(InvalidInputException.class)
                .hasMessageContaining("reserved");
    }
}
