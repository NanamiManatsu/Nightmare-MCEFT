package io.github.nanamimanatsu.mceft.motion;

/** Server sample. Weight is already summed over equipped trees, not the stash. See research 09–11. */
public record Carry(int grams, int strength, int endurance) {
    public Carry {
        if (grams < 0 || strength < 0 || strength > 60 || endurance < 0 || endurance > 60) {
            throw new IllegalArgumentException("Invalid effective attributes");
        }
    }

    // Compare in grams. At strength 15 the walk boundary is exactly 49050, not the rounded HUD value.
    public int threshold(int kg) { return kg * (1000 + 6 * Math.min(strength, 50)); }

    private double progress(int lo, int hi) {
        return Math.clamp((grams - threshold(lo)) / (double) threshold(hi - lo), 0, 1);
    }

    public double load() { return progress(26, 77); }
    public double walkLoad() { return progress(45, 86); }
    public double jumpCost(boolean injured) {
        return 14 * (1 + load()) * (1 - Math.min(.006 * endurance, .30)) * (injured ? 2 : 1);
    }
    public boolean heavy() { return grams > threshold(26); }
    public boolean overloaded() { return grams >= threshold(77); }
    public double walkBase() { return .625 + .092 * strength / 60; }
    public double walkLimit() { return walkBase() * (1 - progress(35, 80)); }
    public double sprintBonus() { return (.5 + .5 * strength / 60) * (1 - .9 * progress(26, 72)); }
    public double capacity() { return 115 * (endurance > 50 ? 1.7 : 1 + .01 * endurance); }

    public double inertia() {
        double x = Math.clamp((grams - 25 * strength) / 73000.0, 0, 1);
        return (x + x * x * x) * .5;
    }

    // The depot has 50% energy and 100% hydration. No food, drugs, injuries or temporary effects.
    public double recovery(double height) {
        return 4.5 * (endurance > 50 ? 1.75 : 1 + .01 * endurance) * (height < .6 ? 1.25 : 1);
    }

    public double walkingCost(double height) {
        if (height < .6) {
            int band = Math.clamp((int) Math.round(height / .166), 0, 3);
            double posture = switch (band) { case 0 -> 1; case 1 -> .83; case 2 -> .66; default -> .5; };
            return (.17 + .53 * load()) * posture;
        }
        double q = walkLoad();
        return q > 0 ? .2 + .3 * q : 0;
    }
}
