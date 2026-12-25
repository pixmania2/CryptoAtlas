package io.cryptoatlas.fix;

/** Thrown by a recipe that recognises a finding but cannot change this code safely. The message says why. */
final class NotAutomatic extends Exception {

    NotAutomatic(String reason) {
        super(reason);
    }
}
