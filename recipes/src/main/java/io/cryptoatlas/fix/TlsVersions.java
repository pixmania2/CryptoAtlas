package io.cryptoatlas.fix;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Lists of TLS versions, which Java, nginx, Kafka and others write with the same names. */
final class TlsVersions {

    static final String NAME = "SSLv2Hello|SSLv2|SSLv3|TLSv1(?:\\.[0-3])?";
    private static final Pattern LIST = Pattern.compile("(?<![\\w.])(?:" + NAME + ")(?:(\\s*,\\s*|[ \\t]+)(?:" + NAME + "))*(?![\\w.])");

    private TlsVersions() {
    }

    /** TLS 1.3 and 1.2, in the direction that the old list had. */
    static List<String> modern(List<String> old) {
        boolean newestFirst = old.size() < 2 || old.getFirst().compareTo(old.get(1)) > 0;
        return newestFirst ? List.of("TLSv1.3", "TLSv1.2") : List.of("TLSv1.2", "TLSv1.3");
    }

    static boolean isModern(List<String> versions) {
        return versions.size() == 2 && versions.containsAll(List.of("TLSv1.3", "TLSv1.2"));
    }

    /** The versions written on a line. */
    static List<String> on(String line) {
        Matcher m = LIST.matcher(line);
        List<String> all = new ArrayList<>();
        if (m.find()) {
            Matcher name = Pattern.compile(NAME).matcher(m.group());
            while (name.find()) {
                all.add(name.group());
            }
        }
        return all;
    }

    /** @param separator used when the old list has only one entry */
    static String replaced(String line, String separator) throws NotAutomatic {
        List<String> old = on(line);
        Matcher m = LIST.matcher(line);
        if (old.isEmpty() || !m.find()) {
            throw new NotAutomatic("The list of TLS versions is not written on one line.");
        }
        if (isModern(old)) {
            throw new NotAutomatic("This already offers TLS 1.3. TLS 1.2 is only there for clients that are older, and can go once none of them is left.");
        }
        String between = m.group(1) == null ? separator : m.group(1);
        return line.substring(0, m.start()) + String.join(between, modern(old)) + line.substring(m.end());
    }
}
