package io.cryptoatlas.core.model;

import java.util.List;

/** Two kinds of evidence that cannot both be the whole truth, such as settings that a server does not follow. */
public record Conflict(String title, String detail, List<Evidence> sides) {

    public Conflict {
        sides = List.copyOf(sides);
    }
}
