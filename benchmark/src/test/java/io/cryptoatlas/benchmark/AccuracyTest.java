package io.cryptoatlas.benchmark;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Fails the build when the scanner drops below the accuracy it is accepted at. Runs without library jars, the harder case. */
class AccuracyTest {

    @ParameterizedTest
    @ValueSource(strings = {"lab", "benchmark/regression/first", "benchmark/regression/second", "benchmark/regression/scripts"})
    void catchesAtLeast95PercentAndIsRightAtLeast95PercentOfTheTime(String folder) throws Exception {
        Benchmark.Score score = Benchmark.score(Path.of("..").toRealPath().resolve(folder), List.of());

        assertEquals(List.of(), score.result().coverage().failedFiles());
        assertTrue(score.caught() >= 95, () -> "missed " + score.missed());
        assertTrue(score.correct() >= 95, () -> "wrongly reported " + score.extra());
    }
}
