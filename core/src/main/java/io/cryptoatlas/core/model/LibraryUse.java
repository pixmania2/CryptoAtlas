package io.cryptoatlas.core.model;

/**
 * Cryptography inside a third-party library.
 *
 * @param calls   calls to a crypto API in the library's compiled code
 * @param reached how many of them the application can reach
 */
public record LibraryUse(String library, int calls, int reached) {
}
