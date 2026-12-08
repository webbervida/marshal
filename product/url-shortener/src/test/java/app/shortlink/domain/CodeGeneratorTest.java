package app.shortlink.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.random.RandomGenerator;
import org.junit.jupiter.api.Test;

class CodeGeneratorTest {

    @Test
    void codesAreSevenAlphanumerics() {
        CodeGenerator generator = new CodeGenerator();
        for (int i = 0; i < 1000; i++) {
            assertThat(generator.next()).matches("^[A-Za-z0-9]{7}$");
        }
    }

    @Test
    void codesAreDistinctInPractice() {
        CodeGenerator generator = new CodeGenerator();
        Set<String> codes = new HashSet<>();
        for (int i = 0; i < 10_000; i++) {
            codes.add(generator.next());
        }
        assertThat(codes).hasSize(10_000);
    }

    @Test
    void usesTheWholeAlphabet() {
        CodeGenerator generator = new CodeGenerator(new Random(42));
        Set<Character> seen = new HashSet<>();
        for (int i = 0; i < 2000; i++) {
            for (char c : generator.next().toCharArray()) {
                seen.add(c);
            }
        }
        assertThat(seen).hasSize(CodeGenerator.ALPHABET.length());
    }

    @Test
    void sameSeedSameCodes() {
        assertThat(new CodeGenerator(new Random(7)).next()).isEqualTo(new CodeGenerator(new Random(7)).next());
    }

    @Test
    void seededCodeIsTheAlphabetLookupOfSevenDrawsFromTheWholeAlphabet() {
        Random seeded = new Random(42);
        Random replay = new Random(42);

        String code = new CodeGenerator(seeded).next();

        StringBuilder expected = new StringBuilder();
        for (int i = 0; i < 7; i++) {
            expected.append(CodeGenerator.ALPHABET.charAt(replay.nextInt(62)));
        }
        assertThat(code).isEqualTo(expected.toString());
    }

    @Test
    void eachCharacterIsOneDrawMappedThroughTheAlphabet() {
        ScriptedRandom random = new ScriptedRandom(0, 25, 26, 51, 52, 61, 1);

        assertThat(new CodeGenerator(random).next()).isEqualTo("AZaz09B");
        assertThat(random.bounds).containsExactly(62, 62, 62, 62, 62, 62, 62);
    }

    @Test
    void consecutiveCodesUseFreshDraws() {
        ScriptedRandom random = new ScriptedRandom(0, 0, 0, 0, 0, 0, 0, 61, 61, 61, 61, 61, 61, 61);
        CodeGenerator generator = new CodeGenerator(random);

        assertThat(generator.next()).isEqualTo("AAAAAAA");
        assertThat(generator.next()).isEqualTo("9999999");
        assertThat(random.bounds).hasSize(14);
    }

    @Test
    void alphabetAndLengthAreFixed() {
        assertThat(CodeGenerator.LENGTH).isEqualTo(7);
        assertThat(CodeGenerator.ALPHABET)
                .isEqualTo("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789")
                .hasSize(62);
    }

    @Test
    void nullRandomIsRefused() {
        assertThatNullPointerException()
                .isThrownBy(() -> new CodeGenerator((RandomGenerator) null))
                .withMessage("random");
    }

    /** Answers nextInt(bound) from a fixed script and records the bounds it was asked for. */
    private static final class ScriptedRandom implements RandomGenerator {
        private final int[] script;
        private int next;
        final List<Integer> bounds = new ArrayList<>();

        ScriptedRandom(int... script) {
            this.script = script;
        }

        @Override
        public int nextInt(int bound) {
            bounds.add(bound);
            return script[next++];
        }

        @Override
        public long nextLong() {
            throw new UnsupportedOperationException("only nextInt(bound) is scripted");
        }
    }
}
