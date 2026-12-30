package io.github.nanamimanatsu.mceft.motion;

import java.util.*;
import java.util.function.Consumer;

import static io.github.nanamimanatsu.mceft.motion.ControlRouter.Phase.*;
import static io.github.nanamimanatsu.mceft.motion.MotionInput.Action.*;

/** Bind only the actions owned by the current scene. Screen edges never become body commands. */
public final class MotionKeys {
    public enum Focus { FIELD, BAG, OTHER }
    private record Edge(long id, MotionInput.Action action) {}

    private static final Set<String> FIELD = Set.of("Inventory", "Walk", "Sprint", "Duck",
            "NextWalkPose", "PreviousWalkPose", "Next", "Previous", "LeanLockLeft", "LeanLockRight",
            "StepLeft", "StepRight", "ScopeZoomIn", "ScopeZoomOut", "NextMagazine", "PreviousMagazine",
            "ReloadWeapon", "QuickReloadWeapon", "ChangeAimScope", "LeftStance", "CheckChamber",
            "Knife", "QuickKnife", "DropBackpack", "Jump", "Vaulting", "Prone", "Nidnod",
            "Slot4", "Slot5", "Slot6", "Slot7", "Slot8", "Slot9", "Slot0");
    private final ControlRouter router;
    private final Consumer<ControlRouter.Signal> trace;
    private final List<Edge> edges = new ArrayList<>();
    private final List<MotionInput.Space> space = new ArrayList<>();
    private Focus focus = Focus.FIELD;
    private ControlProfile profile;
    private double fraction;
    private int leanTap;
    private int shortcut = -1, binding = -1;
    private List<String> slotLabels;
    private boolean inventory, discard;

    public MotionKeys(ControlProfile profile, Consumer<ControlRouter.Signal> trace) {
        this.trace = trace;
        this.profile = profile;
        slotLabels = slotLabels(profile);
        router = new ControlRouter(profile, this::enabled, this::signal);
    }

    private static List<String> slotLabels(ControlProfile profile) {
        return List.of("ThrowGrenade","Knife","SecondaryWeapon","PrimaryWeaponFirst","PrimaryWeaponSecond",
                "Slot4","Slot5","Slot6","Slot7","Slot8","Slot9","Slot0").stream().map(name -> {
            var button = profile.buttons().get(name);
            if (button == null || button.options().isEmpty()) return "—";
            String key = button.options().getFirst().label().replace("Alpha","");
            if (key.matches("Mouse[0-9]")) return "Mb" + (key.charAt(5)-'0'+1);
            return key.replace("LeftControl","Ctrl").replace("LeftShift","Shift").replace("LeftAlt","Alt");
        }).toList();
    }

    public List<String> slotLabels() { return slotLabels; }

    private boolean enabled(String name) {
        return switch (focus) {
            case FIELD -> FIELD.contains(name);
            case BAG -> name.equals("Inventory") || name.equals("ThrowItem") || FIELD.contains(name) && name.startsWith("Slot");
            case OTHER -> false;
        };
    }

    public void select(ControlProfile next) {
        router.select(next, this::enabled);
        profile = next;
        slotLabels = slotLabels(next);
        edges.clear();
        space.clear();
        fraction = leanTap = 0;
        inventory = discard = false;
        shortcut = binding = -1;
    }

    public void focus(Focus next) {
        if (focus == next) return;
        focus = next;
        select(profile);
    }

    public void block(boolean value) { focus(value ? Focus.OTHER : Focus.FIELD); }

    public void press(String key, long now) {
        if (focus == Focus.OTHER) {
            router.quarantine(key);
            return;
        }
        if (isWheelModifier(key)) fraction = 0;
        router.press(key, now);
        if (focus == Focus.FIELD) leanTap = router.axis("LeanX");
    }

    public void release(String key, long now) {
        if (focus == Focus.FIELD) {
            if (isWheelModifier(key)) fraction = 0;
            router.releaseAxisModifier("LeanX", key);
        }
        router.release(key, now);
    }

    private boolean isWheelModifier(String key) {
        for (String action : List.of("NextWalkPose", "PreviousWalkPose", "ScopeZoomIn", "ScopeZoomOut",
                "NextMagazine", "PreviousMagazine"))
            for (var chord : profile.buttons().get(action).options()) if (chord.keys().contains(key)) return true;
        return false;
    }

    public void scroll(double amount, long now) {
        if (focus != Focus.FIELD || !Double.isFinite(amount) || amount == 0) return;
        if (fraction * amount < 0) fraction = 0;
        fraction += Math.clamp(amount, -32.0, 32.0);
        int count = (int) fraction;
        fraction -= count;
        String key = amount > 0 ? "WheelUp" : "WheelDown";
        if (count == 0) router.partial(key, now);
        for (int i = 0; i < Math.abs(count); i++) {
            router.press(key, now);
            router.release(key, now);
        }
    }

    private void signal(ControlRouter.Signal event) {
        trace.accept(event);
        var phase = event.phase();
        long id = event.id();
        if (event.name().equals("Jump") || event.name().equals("Vaulting")) {
            if (phase == END) return; // Jump FIRE already carries the duration of the same press.
            var edge = phase == CANCEL ? MotionInput.Phase.CANCEL :
                    phase == START ? MotionInput.Phase.DOWN : MotionInput.Phase.UP;
            if (space.size() >= 32) {
                space.clear();
                space.add(new MotionInput.Space(id, MotionInput.Phase.CANCEL, 0));
            } else space.add(new MotionInput.Space(id, edge, event.elapsed()));
            return;
        }
        if (event.name().equals("StepLeft") || event.name().equals("StepRight")) {
            boolean left = event.name().equals("StepLeft");
            if (phase == START) add(id, left ? STEP_LEFT : STEP_RIGHT);
            else if (!edges.removeIf(edge -> edge.id == id)) add(id, left ? RETURN_LEFT : RETURN_RIGHT);
            return;
        }
        if (phase == CANCEL) {
            boolean queued = edges.removeIf(e -> e.id == id);
            if (!queued && event.name().equals("LeanLockLeft")) add(id, RELEASE_LEFT);
            if (!queued && event.name().equals("LeanLockRight")) add(id, RELEASE_RIGHT);
            return;
        }
        switch (event.name()) {
            case "Slot4", "Slot5", "Slot6", "Slot7", "Slot8", "Slot9", "Slot0" -> {
                if (phase == END) return;
                int slot = event.name().charAt(4) - '0';
                if (focus == Focus.BAG) binding = slot;
                else if (focus == Focus.FIELD) shortcut = slot;
            }
            case "Inventory" -> inventory = phase != END;
            case "ThrowItem" -> discard = phase != END;
            case "LeanLockLeft" -> add(id, phase == FIRE ? LEFT : phase == START ? HOLD_LEFT : RELEASE_LEFT);
            case "LeanLockRight" -> add(id, phase == FIRE ? RIGHT : phase == START ? HOLD_RIGHT : RELEASE_RIGHT);
            default -> {
                if (phase == END) return;
                switch (event.name()) {
                    case "Walk" -> add(id, WALK);
                    case "Sprint" -> add(id, SPRINT);
                    case "Duck" -> add(id, CROUCH);
                    case "Prone" -> add(id, PRONE);
                    case "NextWalkPose" -> add(id, RAISE);
                    case "PreviousWalkPose" -> add(id, LOWER);
                    case "Next" -> add(id, FASTER);
                    case "Previous" -> add(id, SLOWER);
                    // Unavailable actions own their edges. The trial does not invent a weapon or an item.
                }
            }
        }
    }

    private void add(long id, MotionInput.Action action) {
        if (edges.size() < 32) edges.add(new Edge(id, action));
    }

    public boolean looking() { return focus == Focus.FIELD && router.matches("Nidnod"); }

    public HeadLook.Angles mouse(double x, double y) { return HeadLook.mouse(profile, looking(), x, y); }

    public int takeBinding() { int hit = binding; binding = -1; return hit; }
    public int takeShortcut() { int hit = shortcut; shortcut = -1; return hit; }
    public boolean takeInventory() { boolean hit = inventory; inventory = false; return hit; }
    public boolean takeDiscard() { boolean hit = discard; discard = false; return hit; }

    /** A render-frame read must not advance chords or consume a tap, stance or jump. */
    public MotionInput direction() {
        if (focus != Focus.FIELD || inventory) return MotionInput.STOP;
        int side = leanTap == 0 && router.axis("LeanX") == 0 ? router.axis("MoveX") : 0;
        return new MotionInput(router.axis("MoveY"), side, false, List.of());
    }

    public MotionInput sample(long now) {
        if (focus != Focus.FIELD) return MotionInput.STOP;
        router.advance(now);
        int side = router.axis("MoveX");
        int lean = router.axis("LeanX");
        if (lean == 0) lean = leanTap;
        leanTap = 0;
        var input = new MotionInput(router.axis("MoveY"), lean != 0 ? 0 : side, lean, false,
                edges.stream().map(Edge::action).toList(), space);
        edges.clear();
        space.clear();
        return input;
    }
}
