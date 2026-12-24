package io.cryptoatlas.core.model;

/**
 * Where something was found.
 *
 * @param path   path relative to the scanned folder, always with forward slashes
 * @param line   1-based line, or 0 for something without lines, such as a key store or a server
 * @param symbol enclosing method as {@code Type#method}, or the type alone for field initializers
 */
public record Location(String path, int line, String symbol) {

    /** The path of TLS connections that a recorded program accepted. */
    public static final String INCOMING = "tls://clients";

    @Override
    public String toString() {
        if (path.equals(INCOMING)) {
            return "connections from clients";
        }
        return line == 0 ? path : path + ":" + line;
    }
}
