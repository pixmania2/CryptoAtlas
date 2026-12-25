package io.cryptoatlas.core.drift;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * What changed between two states of a project. Code that only moved is not new: a use counts as moved when the same
 * algorithm disappeared through the same call from the same file, or from a method of the same name.
 *
 * @param added   uses that were not there before
 * @param removed uses that are gone
 * @param moved   uses that are in another method, file or place now
 * @param same    how many uses did not change
 */
public record Comparison(List<Use> added, List<Use> removed, List<Move> moved, int same) {

    public record Move(Use from, Use to) {
    }

    public static Comparison between(List<Use> before, List<Use> after) {
        return between(before, after, Map.of());
    }

    /** @param renamed new paths of renamed files, by their old path */
    public static Comparison between(List<Use> before, List<Use> after, Map<String, String> renamed) {
        Set<Use> old = new LinkedHashSet<>(before);
        Set<Use> now = new LinkedHashSet<>(after);
        // The algorithm is part of the key, because a call can keep its identity while its key size changes elsewhere.
        int same = pair(old, now, u -> u.id() + "|" + u.algorithm(), u -> u.id() + "|" + u.algorithm()).size();
        Function<Use, String> call = u -> "|" + u.api() + "|" + u.algorithm();
        Function<Use, String> path = u -> renamed.getOrDefault(u.path(), u.path());
        List<Move> moved = new ArrayList<>(pair(old, now, u -> path.apply(u) + "|" + u.symbol() + call.apply(u), u -> u.path() + "|" + u.symbol() + call.apply(u)));
        moved.addAll(pair(old, now, u -> path.apply(u) + call.apply(u), u -> u.path() + call.apply(u)));
        Function<Use, String> named = u -> u.symbol() == null || u.symbol().isBlank() ? null : u.symbol() + call.apply(u);
        moved.addAll(pair(old, now, named, named));
        return new Comparison(List.copyOf(now), List.copyOf(old), List.copyOf(moved), same);
    }

    /** The same comparison, after somebody found out that these uses are not new but came from another place. */
    public Comparison withMoves(List<Move> found) {
        List<Use> stillAdded = new ArrayList<>(added);
        List<Use> stillRemoved = new ArrayList<>(removed);
        List<Move> all = new ArrayList<>(moved);
        for (Move m : found) {
            stillAdded.remove(m.to());
            stillRemoved.remove(m.from());
            all.add(m);
        }
        return new Comparison(List.copyOf(stillAdded), List.copyOf(stillRemoved), List.copyOf(all), same);
    }

    /** Takes out of both sets what has the same key. Each use is matched at most once, so a copy of old code is new. */
    private static List<Move> pair(Set<Use> old, Set<Use> now, Function<Use, String> oldKey, Function<Use, String> newKey) {
        Map<String, Deque<Use>> waiting = new HashMap<>();
        for (Use u : old) {
            String key = oldKey.apply(u);
            if (key != null) {
                waiting.computeIfAbsent(key, k -> new ArrayDeque<>()).add(u);
            }
        }
        List<Move> pairs = new ArrayList<>();
        for (Use u : List.copyOf(now)) {
            String key = newKey.apply(u);
            Use from = key == null ? null : waiting.getOrDefault(key, new ArrayDeque<>()).poll();
            if (from != null) {
                pairs.add(new Move(from, u));
                old.remove(from);
                now.remove(u);
            }
        }
        return pairs;
    }
}
