package io.github.nanamimanatsu.mceft.audio;

/** Audible breathing is independent of the sprint gate, hand stamina and fatigue stacks. */
public final class Breathing {
    public static final float LOW = 15f;

    public static boolean audible(float stamina, float oxygen, boolean holdingBreath,
                                   boolean staminaSoundsEnabled) {
        return !holdingBreath && (oxygen < LOW || staminaSoundsEnabled && stamina < LOW);
    }

    private Breathing() {}
}
