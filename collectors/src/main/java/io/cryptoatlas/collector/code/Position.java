package io.cryptoatlas.collector.code;

import java.util.List;

/**
 * A point in a method body.
 *
 * @param order  increases in reading order
 * @param blocks conditional blocks around this point, outermost first. Opposite branches of one {@code if} get ids
 *               that differ only in the lowest bit. Loop ids are negative.
 */
public record Position(int order, List<Integer> blocks) {

    /** True when reaching {@code use} means this point has already run. */
    boolean dominates(Position use) {
        return order < use.order && blocks.size() <= use.blocks.size()
                && blocks.equals(use.blocks.subList(0, blocks.size()));
    }

    /** True when a value assigned here can still be there at {@code use}. */
    boolean mayReach(Position use) {
        for (int i = 0; i < Math.min(blocks.size(), use.blocks.size()); i++) {
            int mine = blocks.get(i);
            int theirs = use.blocks.get(i);
            if (mine != theirs) {
                boolean oppositeBranches = mine > 0 && theirs > 0 && (mine ^ 1) == theirs;
                return !oppositeBranches && order < use.order;
            }
            if (mine < 0) {
                return true; // same loop, so a later assignment reaches an earlier use on the next pass
            }
        }
        return order < use.order;
    }
}
