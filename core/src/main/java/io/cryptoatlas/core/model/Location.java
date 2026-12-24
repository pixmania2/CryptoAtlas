package io.cryptoatlas.core.model;

/**
 * Where something was found.
 *
 * @param path   path relative to the scanned folder, always with forward slashes
 * @param line   1-based line
 * @param symbol enclosing method as {@code Type#method}, or the type alone for field initializers
 */
public record Location(String path, int line, String symbol) {

    @Override
    public String toString() {
        return path + ":" + line;
    }
}
