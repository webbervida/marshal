package dev.marshal.approvals;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ProfileTest {

    @Test
    void normalAdmitsOnlyRealHumans() {
        assertThat(Profile.NORMAL.admits(Role.HUMAN, Role.HUMAN)).isTrue();
        assertThat(Profile.NORMAL.admits(Role.PLATFORM_APPROVER, Role.HUMAN)).isTrue();
        assertThat(Profile.NORMAL.admits(Role.PLATFORM_APPROVER, Role.PLATFORM_APPROVER))
                .isTrue();
        assertThat(Profile.NORMAL.admits(Role.HUMAN, Role.PLATFORM_APPROVER)).isFalse();
        assertThat(Profile.NORMAL.admits(Role.DEMO_HUMAN, Role.HUMAN)).isFalse();
        assertThat(Profile.NORMAL.admits(Role.CI_SCRIPTED_NOT_HUMAN, Role.HUMAN))
                .isFalse();
    }

    @Test
    void demoAddsDemoKeysAndCiAddsScriptedKeysOnly() {
        assertThat(Profile.DEMO.admits(Role.DEMO_HUMAN, Role.HUMAN)).isTrue();
        assertThat(Profile.DEMO.admits(Role.CI_SCRIPTED_NOT_HUMAN, Role.HUMAN)).isFalse();
        assertThat(Profile.CI.admits(Role.CI_SCRIPTED_NOT_HUMAN, Role.PLATFORM_APPROVER))
                .isTrue();
        assertThat(Profile.CI.admits(Role.DEMO_HUMAN, Role.HUMAN)).isFalse();
    }

    @Test
    void onlyRealHumansAreReleasableOrRequirable() {
        assertThat(Role.HUMAN.releasable()).isTrue();
        assertThat(Role.PLATFORM_APPROVER.releasable()).isTrue();
        assertThat(Role.DEMO_HUMAN.releasable()).isFalse();
        assertThat(Role.CI_SCRIPTED_NOT_HUMAN.releasable()).isFalse();
        assertThat(Role.DEMO_HUMAN.requirable()).isFalse();
    }

    @Test
    void wireNamesRoundTrip() {
        for (Profile p : Profile.values()) {
            assertThat(Profile.fromWire(p.wire())).isEqualTo(p);
        }
    }
}
