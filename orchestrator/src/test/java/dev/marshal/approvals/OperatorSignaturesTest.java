package dev.marshal.approvals;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Operator commands are attributed by the key that signed them, never by the operating-system user. */
class OperatorSignaturesTest {

    @TempDir
    static Path dir;

    static TrustFixture f;

    @BeforeAll
    static void keys() throws Exception {
        f = TrustFixture.create(dir);
    }

    static final Map<String, Object> STOP = Map.of("run", "r1", "command", "stop", "reason", "x");

    @Test
    void aPersonsKeyRecordsAsHumanAndVerifies() {
        OperatorSignatures.Signed s = OperatorSignatures.sign(f.trust(), f.key(TrustFixture.HUMAN), null, STOP);
        assertThat(s.actor()).isEqualTo("human:" + TrustFixture.HUMAN);
        assertThat(s.role()).isEqualTo(Role.HUMAN);
        assertThat(OperatorSignatures.verify(f.trust(), s.principal(), s.statement(), s.signature()))
                .isTrue();
    }

    @Test
    void theCiKeyRecordsAsCiNotAsAPerson() {
        OperatorSignatures.Signed s = OperatorSignatures.sign(f.trust(), f.key(TrustFixture.CI), null, STOP);
        assertThat(s.actor()).isEqualTo("ci:" + TrustFixture.CI);
    }

    @Test
    void aKeyWithoutARoleCannotSign() {
        assertThatThrownBy(() -> OperatorSignatures.sign(f.trust(), f.key(TrustFixture.MALLORY), null, STOP))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void claimingAnotherPrincipalFails() {
        assertThatThrownBy(() -> OperatorSignatures.sign(f.trust(), f.key(TrustFixture.CI), TrustFixture.HUMAN, STOP))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("does not verify");
    }

    @Test
    void anAlteredStatementDoesNotVerify() {
        OperatorSignatures.Signed s = OperatorSignatures.sign(f.trust(), f.key(TrustFixture.HUMAN), null, STOP);
        String altered = s.statement().replace("\"stop\"", "\"resume\"");
        assertThat(OperatorSignatures.verify(f.trust(), s.principal(), altered, s.signature()))
                .isFalse();
    }

    @Test
    void anApprovalSignatureIsNotAnOperatorSignature() {
        String statement = "{\"command\":\"stop\",\"run\":\"r1\"}";
        String approvalSig = SshSignatures.sign(statement.getBytes(StandardCharsets.UTF_8), f.key(TrustFixture.HUMAN));
        assertThat(OperatorSignatures.verify(f.trust(), TrustFixture.HUMAN, statement, approvalSig))
                .isFalse();
    }
}
