package app.shortlink.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class OwnerIdTest {

    @Test
    void toStringIsTheOwnerName() {
        assertThat(new OwnerId("alice-owner-1")).hasToString("alice-owner-1");
        assertThat(new OwnerId(" padded ").toString()).isEqualTo(" padded ");
    }

    @Test
    void equalityIsByValue() {
        assertThat(new OwnerId("bob")).isEqualTo(new OwnerId("bob")).isNotEqualTo(new OwnerId("Bob"));
        assertThat(new OwnerId("bob").value()).isEqualTo("bob");
        assertThat(new OwnerId("bob")).hasSameHashCodeAs(new OwnerId("bob"));
        assertThat(new OwnerId("bob")).isNotEqualTo(null).isNotEqualTo("bob");
    }

    @Test
    void valueIsKeptExactlyIncludingSurroundingWhitespace() {
        assertThat(new OwnerId(" carol ").value()).isEqualTo(" carol ");
        assertThat(new OwnerId("x").value()).isEqualTo("x");
    }

    @Test
    void nullIsRefused() {
        assertThatNullPointerException().isThrownBy(() -> new OwnerId(null)).withMessage("value");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "\t", " \n "})
    void blankIsRefused(String value) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new OwnerId(value))
                .withMessage("owner must not be blank");
    }
}
