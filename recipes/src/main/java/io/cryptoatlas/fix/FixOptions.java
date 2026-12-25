package io.cryptoatlas.fix;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * @param home            where temporary copies and earlier test results are kept
 * @param mavenRepository local Maven repository, only read, for exact type names
 * @param image           image with Maven and Java to build in; null to choose one by the project's Java version
 * @param docker          more options for the one container that may use the network, such as those for a proxy
 * @param memoryMegabytes the most memory a container gets
 * @param limit           the longest that a build may take
 */
public record FixOptions(Path home, Path mavenRepository, String image, List<String> docker, int memoryMegabytes, Duration limit) {

    /** Options from the environment: {@code ATLAS_FIX_IMAGE}, {@code ATLAS_FIX_DOCKER}, {@code ATLAS_FIX_MEMORY} and {@code ATLAS_FIX_MINUTES}. */
    public static FixOptions fromEnvironment(Path home) {
        String image = System.getenv("ATLAS_FIX_IMAGE");
        return new FixOptions(home.toAbsolutePath().normalize(), Path.of(System.getProperty("user.home"), ".m2", "repository"),
                image == null || image.isBlank() ? null : image, words(System.getenv("ATLAS_FIX_DOCKER")),
                number("ATLAS_FIX_MEMORY", 3000), Duration.ofMinutes(number("ATLAS_FIX_MINUTES", 30)));
    }

    private static int number(String name, int fallback) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return Integer.parseInt(value.strip());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(name + " needs a whole number, not \"" + value + "\"");
        }
    }

    /** Splits at spaces, except inside double quotes. */
    private static List<String> words(String text) {
        List<String> words = new ArrayList<>();
        Matcher m = Pattern.compile("\"([^\"]*)\"|(\\S+)").matcher(text == null ? "" : text);
        while (m.find()) {
            words.add(m.group(1) != null ? m.group(1) : m.group(2));
        }
        return words;
    }
}
