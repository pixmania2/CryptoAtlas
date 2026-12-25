package io.cryptoatlas.fix;

import java.util.List;
import java.util.Map;

/**
 * What happened to one fix, with the evidence.
 *
 * @param recipe    the recipe that was used, or null for a written plan
 * @param algorithm what the finding is about
 * @param commit    the commit that was copied, or null when the folder has no Git history
 * @param solved    every finding that is gone after the change, as text for people
 * @param files     new text of each changed file, which is what a branch gets
 * @param plan      steps for a person when no safe automatic change exists; otherwise null
 */
public record FixReport(String findingId, String algorithm, String place, String recipe, String title, String summary, Result result,
                        List<Stage> stages, String diff, Map<String, String> files, List<String> solved, List<String> caveats, WrittenPlan plan,
                        String commit, List<String> images, String toolVersion, double seconds) {

    public enum Result {
        /** All six steps passed. */
        PASSED,
        /** A step showed that the change does not work. */
        FAILED,
        /** Something needed for the proof could not be done, so nothing is claimed. */
        INCOMPLETE,
        /** A person has to do it. */
        PLAN
    }

    public enum Outcome {
        PASSED, FAILED,
        /** It could not be shown here; the text says why. */
        NOT_SHOWN,
        /** An earlier step ended the run. */
        NOT_RUN
    }

    /** One of the six steps. */
    public record Stage(String name, Outcome outcome, String summary, List<Check> checks) {
        public Stage {
            checks = List.copyOf(checks);
        }
    }

    public record Check(String name, Outcome outcome, String detail) {
    }
}
