package io.cryptoatlas.core.risk;

/**
 * What the scores assume. Everything here is a judgement, so everything here can be changed.
 *
 * @param qDay           the year by which a capable quantum computer is as likely as not
 * @param migrationYears how long the change to post-quantum cryptography will take, when no plan says
 * @param exposureWeight how much exposure counts, from 0 to 1; how critical a part is counts for the rest
 * @param withdrawn      how much an algorithm that is withdrawn but not broken counts, compared with a broken one
 */
public record Assumptions(double qDay, double migrationYears, double exposureWeight, double withdrawn) {

    public static final Assumptions START = new Assumptions(QDay.MIDDLE, 5, 0.4, 0.5);

    public Assumptions {
        require(qDay >= 2027 && qDay <= 2100, "Q-Day must be a year from 2027 to 2100.");
        require(migrationYears >= 0 && migrationYears <= 50, "The migration must take 0 to 50 years.");
        require(exposureWeight >= 0 && exposureWeight <= 1, "The weight of exposure must be from 0 to 1.");
        require(withdrawn >= 0 && withdrawn <= 1, "The weight of withdrawn algorithms must be from 0 to 1.");
    }

    private static void require(boolean valid, String message) {
        if (!valid) { // also catches NaN, for which every comparison is false
            throw new IllegalArgumentException(message);
        }
    }
}
