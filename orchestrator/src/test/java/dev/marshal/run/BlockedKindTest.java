package dev.marshal.run;

import static org.assertj.core.api.Assertions.assertThat;

import dev.marshal.engine.FailureKind;
import org.junit.jupiter.api.Test;

class BlockedKindTest {

    @Test
    void aFirstBlockIsRetriedAndABlockRightAfterABlockGoesToAPerson() {
        assertThat(LiveExecutor.blockedKind(null)).isEqualTo(FailureKind.PERMANENT);
        assertThat(LiveExecutor.blockedKind("quality gate failed: ...")).isEqualTo(FailureKind.PERMANENT);
        assertThat(LiveExecutor.blockedKind(LiveExecutor.BLOCKED_PREFIX + "no PIT tool"))
                .isEqualTo(FailureKind.BLOCKED);
    }
}
