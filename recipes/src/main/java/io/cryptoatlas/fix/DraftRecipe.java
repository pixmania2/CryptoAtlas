package io.cryptoatlas.fix;

import io.cryptoatlas.core.model.Finding;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Puts the edits of a {@link Draft} into the copy. It is made for one finding and is not in {@link Recipes}. */
record DraftRecipe(Draft draft) implements Recipe {

    @Override
    public String id() {
        return Draft.RECIPE;
    }

    @Override
    public String title() {
        return "Change drafted by " + draft.author();
    }

    @Override
    public boolean covers(Finding finding) {
        return true;
    }

    @Override
    public Change change(Finding finding, Workspace project) throws NotAutomatic {
        Map<String, String> files = new LinkedHashMap<>();
        for (Draft.Edit edit : draft.edits()) {
            String file = files.containsKey(edit.path()) ? files.get(edit.path()) : project.read(edit.path());
            String changed = Draft.apply(file, edit);
            if (changed == null) {
                throw new NotAutomatic("The draft does not fit " + edit.path() + " as it is in the last commit. Commit your changes and ask for a new draft.");
            }
            files.put(edit.path(), changed);
        }
        List<String> caveats = new ArrayList<>(List.of(draft.author() + " wrote this change. No person and no recipe stands behind it, so read every line."));
        draft.risks().forEach(r -> caveats.add("The model says: " + r));
        return new Change("The model describes its change so: " + draft.summary(), files, null, List.of(), List.of(), caveats);
    }
}
