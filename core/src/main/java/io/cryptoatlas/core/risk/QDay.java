package io.cryptoatlas.core.risk;

/**
 * The chance that a quantum computer able to break RSA-2048 exists by a given year. Nobody knows the year, so this is a
 * range around a middle year that the reader can move.
 *
 * <p>The shape is a log-normal curve through the midpoints of the Global Risk Institute's 2025 survey of 26 experts,
 * published in March 2026: 28 to 49% within 10 years and 51 to 70% within 15 years. Those midpoints put the middle at
 * 12.4 years.
 */
public final class QDay {

    public static final String SOURCE = "https://globalriskinstitute.org/publication/quantum-threat-timeline-report-2025b/";
    /** The survey's answers count from here. */
    static final double START = 2026.0;
    /** How wide the range is, on a logarithmic scale. */
    static final double SPREAD = 0.726;
    /** The middle year for the survey's highest, middle and lowest estimates, rounded. */
    public static final double EARLY = 2036;
    public static final double MIDDLE = 2038;
    public static final double LATE = 2041;

    private QDay() {
    }

    /** @param middle the year by which the chance is one half */
    public static double chanceBefore(double year, double middle) {
        return year <= START ? 0 : normal(Math.log((year - START) / (middle - START)) / SPREAD);
    }

    /** The year by which the chance reaches {@code chance}. */
    public static double yearOf(double chance, double middle) {
        double low = START;
        double high = START + 100_000;
        for (int i = 0; i < 80; i++) {
            double half = (low + high) / 2;
            if (chanceBefore(half, middle) < chance) {
                low = half;
            } else {
                high = half;
            }
        }
        return high;
    }

    /** The normal distribution, by the approximation 26.2.17 of Abramowitz and Stegun. Its error is below 0.0000001. */
    private static double normal(double x) {
        double t = 1 / (1 + 0.2316419 * Math.abs(x));
        double tail = Math.exp(-x * x / 2) / Math.sqrt(2 * Math.PI)
                * t * (0.319381530 + t * (-0.356563782 + t * (1.781477937 + t * (-1.821255978 + t * 1.330274429))));
        return x >= 0 ? 1 - tail : tail;
    }
}
