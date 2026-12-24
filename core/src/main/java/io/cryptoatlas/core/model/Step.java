package io.cryptoatlas.core.model;

/** One hop in the path a value took to reach a crypto call, so a person can check the reasoning. */
public record Step(String description, Location location) {
}
