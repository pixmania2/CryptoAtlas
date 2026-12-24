package io.cryptoatlas.core.plan;

import java.util.List;

/**
 * An order of work, and what it does to the risk.
 *
 * @param steps   in the order they are done
 * @param curve   the risk over time, with this plan and without any
 * @param unknown findings whose algorithm is not known; no score or step counts them
 */
public record Plan(List<Step> steps, List<Point> curve, double days, double years, int unknown) {

    /**
     * @param id       stays the same from scan to scan
     * @param parts    keys of the parts it changes, see {@link Scenario#part}
     * @param findings what it puts right
     * @param needs    ids of the steps that must be finished first
     * @param wave     counted from 1
     * @param start    years from now
     * @param end      years from now
     * @param before   risk points of its findings if they were left alone for as long as the assumptions say
     * @param after    risk points that remain because data was already exposed when it is done
     * @param reason   why it comes at this point
     * @param advice   what to know before starting
     */
    public record Step(String id, Change change, String title, String system, List<String> parts, List<String> findings, List<Need> needs,
                       double days, boolean estimated, int wave, double start, double end, double before, double after, String reason, String advice) {
    }

    public record Need(String step, String why) {
    }

    /**
     * @param years   from now
     * @param planned risk points when the plan is followed
     * @param nothing risk points when nothing is done
     */
    public record Point(double years, double planned, double nothing) {
    }
}
