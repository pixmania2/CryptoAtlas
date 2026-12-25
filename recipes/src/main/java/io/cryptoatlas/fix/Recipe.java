package io.cryptoatlas.fix;

import io.cryptoatlas.core.model.Finding;

/** A curated change for one kind of finding. A recipe edits files; it never decides by itself that its change works. */
interface Recipe {

    /** Short and stable, such as {@code java-digest}. It is part of branch names. */
    String id();

    String title();

    /** Whether this recipe is meant for the finding. Reads nothing but the finding. */
    boolean covers(Finding finding);

    /** @throws NotAutomatic when this place needs a person */
    Change change(Finding finding, Workspace project) throws NotAutomatic;
}
