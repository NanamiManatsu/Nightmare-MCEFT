package io.github.nanamimanatsu.mceft.audio.ambient;

import org.junit.jupiter.api.Test;

import static io.github.nanamimanatsu.mceft.audio.ambient.WindLayer.Season.*;
import static org.junit.jupiter.api.Assertions.*;

class WindLayerTest {
    private static void expect(WindLayer wind, double light, double medium, double strong) {
        assertEquals(light, wind.light(), 1e-6);
        assertEquals(medium, wind.medium(), 1e-6);
        assertEquals(strong, wind.strong(), 1e-6);
    }

    private static WindLayer start(double magnitude) {
        var wind = new WindLayer(1);
        wind.update(magnitude, TEMPERATE, 0);
        return wind;
    }

    @Test void firstSampleIsImmediateAndUpperBandEdgesAreInclusive() {
        expect(start(0), 0.12, 0, 0);
        expect(start(0.2), 0.12, 0, 0);
        expect(start(Math.nextUp(0.2)), 0, 0.11, 0);
        expect(start(0.4), 0, 0.22, 0);
        expect(start(Math.nextUp(0.4)), 0, 0, 0.2);
        expect(start(2), 0, 0, 0.5);
    }

    @Test void smallChangesAccumulateFromLastRefreshInBothDirections() {
        var wind = start(Math.sqrt(0.0125));
        wind.update(0.25, TEMPERATE, 1); // 0.25² - 0.0125 = 0.05 exactly
        expect(wind, 0.12, 0, 0);
        wind.update(0.31, TEMPERATE, 1);
        expect(wind, 0, 0.31 * 0.55, 0);
        wind.update(0.39, TEMPERATE, 1);
        wind.update(0.41, TEMPERATE, 1);
        expect(wind, 0, 0.39 * 0.55, 0);
        wind.update(0.46, TEMPERATE, 1);
        expect(wind, 0, 0, 0.23);
        wind.update(0.4, TEMPERATE, 1);
        expect(wind, 0, 0.22, 0);
    }

    @Test void seasonForcesRefreshAndZeroDurationSwitchesInstantly() {
        var wind = new WindLayer(0);
        wind.update(0.39, TEMPERATE, 0);
        wind.update(0.41, WINTER, 0);
        expect(wind, 0, 0, 0.41 * 0.55);
        wind.update(0.41, STORM, 0);
        expect(wind, 0, 0, 0.41);
        wind.update(2, STORM, 0);
        expect(wind, 0, 0, 1);
    }

    @Test void busyFadeDefersWindRefreshWithoutLosingTheChange() {
        var wind = start(0.1);
        wind.update(0.4, TEMPERATE, 0.5);
        wind.update(0.8, TEMPERATE, 0.5);
        expect(wind, 0, 0.22, 0);
        wind.update(0.8, TEMPERATE, 1);
        expect(wind, 0, 0, 0.4);
    }

    @Test void seasonRetargetsFromTheAudibleMixAndFinishesInOneFade() {
        var wind = start(0.1);
        wind.update(0.4, TEMPERATE, 0.5);
        expect(wind, 0.06, 0.11, 0);
        wind.update(0.4, STORM, 0);
        expect(wind, 0.06, 0.11, 0);
        wind.update(0.4, STORM, 0.25);
        wind.update(0.4, STORM, 0.25);
        expect(wind, 0.03, 0.255, 0);
        wind.update(0.4, STORM, 0.5);
        expect(wind, 0, 0.4, 0);
    }

    @Test void invalidInputsLeaveCurrentMixIntact() {
        var wind = start(0.4);
        for (double bad : new double[] {-1, Double.NaN, Double.POSITIVE_INFINITY}) {
            assertThrows(IllegalArgumentException.class, () -> new WindLayer(bad));
            assertThrows(IllegalArgumentException.class, () -> wind.update(bad, STORM, 1));
            assertThrows(IllegalArgumentException.class, () -> wind.update(1, STORM, bad));
        }
        assertThrows(NullPointerException.class, () -> wind.update(1, null, 1));
        expect(wind, 0, 0.22, 0);
    }
}
