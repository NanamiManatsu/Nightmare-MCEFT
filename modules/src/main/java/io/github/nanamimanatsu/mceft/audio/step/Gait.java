package io.github.nanamimanatsu.mceft.audio.step;

public enum Gait {
    WALK, RUN, CROUCH, LAND, STOP, TURN, CRAWL, JUMP, PRONE_DROP, GEAR_SHIFT,
    VAULT_START(Stage.START, 50), VAULT_GRAB(Stage.GRAB, 50, "gear/vault"),
    VAULT_SLIDE(Stage.SLIDE, 40), VAULT_END(Stage.END, 80, "gear/vault"),
    SPRINT_VAULT_START(Stage.START, 60), SPRINT_VAULT_GRAB(Stage.GRAB, 60, "gear/sprint_vault"),
    SPRINT_VAULT_SLIDE(Stage.SLIDE, 60), SPRINT_VAULT_END(Stage.END, 40, "gear/sprint_vault"),
    CLIMB_START(Stage.START, 50), CLIMB_GRAB(Stage.GRAB, 50, "gear/climb"),
    CLIMB_SLIDE(Stage.SLIDE, 30), CLIMB_END(Stage.END, 30, "gear/climb");

    private enum Stage { START, GRAB, SLIDE, END }
    private final Stage stage;
    private final String gear;
    private final int volume;

    Gait() { this(null, 100); }
    Gait(Stage stage, int volume) { this(stage, volume, null); }
    Gait(Stage stage, int volume, String gear) {
        this.stage = stage;
        this.gear = gear;
        this.volume = volume;
    }

    public boolean crossing() { return stage != null; }
    public boolean onObstacle() { return stage == Stage.GRAB || stage == Stage.SLIDE; }
    public boolean ending() { return stage == Stage.END; }
    public String crossingGear() { return gear; }

    // Neutral character. Sprint end shares the full-level LAND samples, so include
    // its bank's 0.8 factor here, once, alongside the animation's 0.5 ceiling.
    public StepMix crossingMix() {
        if (!crossing()) throw new IllegalStateException("Not a crossing event");
        return new StepMix(volume, 0, gear == null ? 0 : 100);
    }
}
