package io.github.nanamimanatsu.mceft.audio.ambient;

import io.github.nanamimanatsu.mceft.audio.ambient.PrecipitationLayer.Profile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PrecipitationLayerTest {
    private static final Profile OUTSIDE = new Profile(0, 0, 1, 1);
    private static final Profile HALL = new Profile(10, 20, 0, 1);

    private static void weights(PrecipitationLayer layer, double light, double medium, double heavy) {
        assertEquals(light, layer.light(), 1e-6);
        assertEquals(medium, layer.medium(), 1e-6);
        assertEquals(heavy, layer.heavy(), 1e-6);
    }

    @Test void thresholdsAreStrictAndTheWetterInputWins() {
        var layer = new PrecipitationLayer(0, 0, 0);
        layer.update(.01, 0, OUTSIDE, 1, true, 0);
        weights(layer, 0, 0, 0);
        layer.update(Math.nextUp(.01), 0, OUTSIDE, 1, false, 0);
        weights(layer, 1, 0, 0);
        layer.update(.2, .1, OUTSIDE, 1, false, 0);
        weights(layer, 1, 0, 0);
        layer.update(.1, Math.nextUp(.2), OUTSIDE, 1, false, 0);
        weights(layer, 0, 1, 0);
        layer.update(.7, .6, OUTSIDE, 1, false, 0);
        weights(layer, 0, 1, 0);
        layer.update(.7, Math.nextUp(.7), OUTSIDE, 1, false, 0);
        weights(layer, 0, 0, 1);
    }

    @Test void listenersStartAtTheirOwnHeightAndClampAtTheRoomBounds() {
        var a = new PrecipitationLayer(1, 0, 0);
        var b = new PrecipitationLayer(1, 0, 0);
        var room = new Profile(-4, 4, .8, .2);
        a.update(1, 0, room, -5, true, 0);
        b.update(1, 0, room, 0, false, 0);
        weights(a, 0, 0, .8);
        weights(b, 0, 0, .5);
        a.update(1, 0, room, 5, false, 0);
        weights(a, 0, 0, .2);
        weights(b, 0, 0, .5);
    }

    @Test void roomChangesUseOrdinaryFadeAndDoNotWaitForTheHeightThreshold() {
        var layer = new PrecipitationLayer(1, 4, .3);
        layer.update(.3, 0, OUTSIDE, 0, false, 0);
        layer.update(.3, 0, HALL, 18, true, .5);
        weights(layer, 0, .9, 0);
        layer.update(.4, 0, OUTSIDE, 0, true, 0);
        weights(layer, 0, .9, 0);
        layer.update(.4, 0, OUTSIDE, 0, false, .5);
        weights(layer, 0, .95, 0);
    }

    @Test void heightChangesAccumulateAndDoNotRestartAnActiveFade() {
        var layer = new PrecipitationLayer(1, 2, .05);
        layer.update(.1, 0, HALL, 15, true, 0);
        layer.update(.1, 0, HALL, 15.3, false, 2);
        layer.update(.1, 0, HALL, 15.5, false, 2);
        weights(layer, .5, 0, 0);
        layer.update(.1, 0, HALL, 19, false, 1);
        weights(layer, .7, 0, 0);
        layer.update(.1, 0, HALL, 11, false, 1);
        weights(layer, .9, 0, 0);
        layer.update(.1, 0, HALL, 11, false, 1);
        weights(layer, .5, 0, 0);
    }

    @Test void interruptedBandChangesPreserveAllWeightsAndFadeToSilence() {
        var layer = new PrecipitationLayer(1, 2, .05);
        layer.update(.1, 0, OUTSIDE, 0, true, 0);
        layer.update(.3, 0, OUTSIDE, 0, false, .5);
        weights(layer, .5, .5, 0);
        layer.update(.8, 0, OUTSIDE, 0, false, 0);
        weights(layer, .5, .5, 0);
        layer.update(.9, 0, OUTSIDE, 0, false, .5);
        weights(layer, .25, .25, .5);
        layer.update(0, 0, OUTSIDE, 0, false, .5);
        weights(layer, .125, .125, .25);
        layer.update(0, 0, OUTSIDE, 0, false, 10);
        weights(layer, 0, 0, 0);
    }

    @Test void weatherChangeDuringHeightFadeUsesLatestHeightAndOrdinaryDuration() {
        var layer = new PrecipitationLayer(1, 2, 0);
        layer.update(.1, 0, HALL, 14, true, 0);
        layer.update(.1, 0, HALL, 18, false, 1);
        weights(layer, .6, 0, 0);
        layer.update(.5, 0, HALL, 15, false, .5);
        weights(layer, .3, .25, 0);
        layer.update(.5, 0, HALL, 15, false, .5);
        weights(layer, 0, .5, 0);
    }

    @Test void rejectsInvalidSettingsAndFramesBeforeTheyCanAffectTheMix() {
        assertThrows(IllegalArgumentException.class, () -> new Profile(2, 2, .1, .2));
        assertThrows(IllegalArgumentException.class, () -> new Profile(2, 4, .1, Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> new PrecipitationLayer(-1, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new PrecipitationLayer(1, 0, 1.5));
        var layer = new PrecipitationLayer(1, 0, 0);
        layer.update(.5, 0, OUTSIDE, 0, true, 0);
        assertThrows(IllegalArgumentException.class, () -> layer.update(0, 0, HALL, 11, true, -1));
        assertThrows(IllegalArgumentException.class, () -> layer.update(Double.NaN, 0, HALL, 11, true, 1));
        weights(layer, 0, 1, 0);
    }
}
