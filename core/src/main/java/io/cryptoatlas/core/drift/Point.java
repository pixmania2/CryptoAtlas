package io.cryptoatlas.core.drift;

import java.util.List;
import java.util.Map;

/**
 * One moment in the history of a project.
 *
 * @param uses    everything that was there
 * @param added   what came since the point before; everything, for the first point
 * @param removed what went since the point before
 * @param renamed files that were renamed since the point before: new path by old path
 */
public record Point(Revision revision, List<Use> uses, List<Arrival> added, List<Use> removed, int moved, Map<String, String> renamed) {

    /** @param by the commit that wrote the line, or null when it cannot be told */
    public record Arrival(Use use, Revision by) {
    }
}
