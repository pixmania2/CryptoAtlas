package io.cryptoatlas.fix;

import java.util.List;

/**
 * A change that a language model wrote for one finding. It is only a proposal: it goes through the same six steps as a
 * recipe, and because nobody wrote a check for it, it can never count as proven.
 *
 * @param author the model that wrote it
 * @param risks  what the model says could break
 */
public record Draft(String author, String summary, List<String> risks, List<Edit> edits) {

    /** @param old text that is in the file exactly once, with \n at the end of each line */
    public record Edit(String path, String old, String text) {
    }

    public static final String RECIPE = "ai-draft";

    public Draft {
        risks = List.copyOf(risks);
        edits = List.copyOf(edits);
    }

    /** @return the file with this edit, or null when the old text is not there exactly once */
    public static String apply(String file, Edit edit) {
        boolean windows = file.contains("\r\n");
        String text = windows ? file.replace("\r\n", "\n") : file;
        int at = edit.old.isEmpty() ? -1 : text.indexOf(edit.old);
        if (at < 0 || text.indexOf(edit.old, at + 1) >= 0) {
            return null;
        }
        String changed = text.substring(0, at) + edit.text + text.substring(at + edit.old.length());
        return windows ? changed.replace("\n", "\r\n") : changed;
    }
}
