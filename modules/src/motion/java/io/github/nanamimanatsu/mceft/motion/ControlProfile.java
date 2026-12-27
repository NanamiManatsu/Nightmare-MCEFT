package io.github.nanamimanatsu.mceft.motion;

import java.util.*;

/** Immutable device bindings. Input eligibility is decided separately by the active screen / body. */
public record ControlProfile(Map<String, Binding> buttons, Map<String, Axis> axes, int doubleClickMs,
                             double sensitivity, double aimSensitivity, boolean invertX, boolean invertY) {
    public enum Trigger { Press, Release, Continuous, DoubleClick }

    /** A physical chord is unordered. The dispatcher keeps the actual order and times of its edges. */
    public record Chord(Set<String> keys) {
        public Chord {
            keys = Set.copyOf(keys);
            if (keys.size() > 4 || keys.stream().anyMatch(k -> !k.matches("[A-Za-z][a-zA-Z0-9]{0,30}")))
                throw new IllegalArgumentException("Invalid input chord");
        }
        static Chord of(String s) {
            return new Chord(s.isEmpty() ? Set.of() : Set.of(s.split("\\+")));
        }
        public boolean fits(Set<String> down) { return !keys.isEmpty() && down.containsAll(keys); }
        public String label() { return String.join("+", new TreeSet<>(keys)); }
    }

    public record Binding(Trigger trigger, List<Chord> options) {
        public Binding {
            Objects.requireNonNull(trigger);
            options = options.stream().filter(c -> !c.keys().isEmpty()).distinct().toList();
        }
    }
    public record Pair(Chord positive, Chord negative) {}
    public record Axis(List<Pair> pairs, boolean inverted) {
        public Axis {
            pairs = pairs.stream().filter(p -> !p.positive.keys.isEmpty() || !p.negative.keys.isEmpty()).distinct().toList();
        }
        public int value(Set<String> down) {
            boolean positive = false, negative = false;
            for (Pair pair : pairs) {
                positive |= pair.positive.fits(down);
                negative |= pair.negative.fits(down);
            }
            return Boolean.compare(positive, negative) * (inverted ? -1 : 1);
        }
    }

    public ControlProfile {
        buttons = Collections.unmodifiableMap(new LinkedHashMap<>(buttons));
        axes = Map.copyOf(axes);
        if (doubleClickMs < 1 || doubleClickMs > 2000 || !Double.isFinite(sensitivity) || sensitivity < 0
                || !Double.isFinite(aimSensitivity) || aimSensitivity < 0)
            throw new IllegalArgumentException("Invalid mouse or timing settings");
    }

    public Map<Chord, List<String>> shared() {
        Map<Chord, List<String>> groups = new LinkedHashMap<>();
        buttons.forEach((name, binding) -> binding.options.forEach(key ->
                groups.computeIfAbsent(key, ignored -> new ArrayList<>()).add(name)));
        groups.values().removeIf(names -> names.size() == 1);
        return groups;
    }

    /** Project defaults, independent of local files. Names are also the import identifiers. */
    public static ControlProfile defaults() {
        var buttons = new LinkedHashMap<String, Binding>();
        bind(buttons, Trigger.Press, """
                Inventory=Tab Walk=CapsLock Sprint=LeftShift Prone=X LeftStance=Mouse4
                NextWalkPose=C+WheelUp PreviousWalkPose=C+WheelDown Next=WheelUp Previous=WheelDown
                ThrowItem=Delete TogglePinMode=P ToggleLockMode=L WeaponMounting=V Aim=Mouse1
                ShootingMode=B CheckFireMode=LeftAlt+B NextMagazine=R+WheelUp PreviousMagazine=R+WheelDown
                UnloadMagazine=LeftAlt+R CheckAmmo=LeftAlt+T CheckChamber=LeftShift+T ChamberUnload=LeftControl+R
                ChangeAimScope=LeftControl+Mouse1 ChangeAimScopeMagnification=LeftAlt+Mouse1
                OpticCalibrationSwitchUp=PageUp OpticCalibrationSwitchDown=PageDown
                ScopeZoomIn=LeftAlt+WheelUp ScopeZoomOut=LeftAlt+WheelDown ExamineWeapon=L
                FoldStock=LeftAlt+L ToggleBipods=LeftControl+V PrimaryWeaponFirst=Alpha2 PrimaryWeaponSecond=Alpha3
                Knife=U SecondaryWeapon=Alpha1 ThrowGrenade=G ToggleGoggles=N ToggleVoip= Tactical=T
                NextTacticalDevice=LeftControl+T ToggleTacticalInteraction=T+B WatchTime=O Breath=LeftAlt
                MakeScreenshot=SysReq ToggleInfo=I Console=BackQuote ChangePointOfView=Home
                """);
        bind(buttons, Trigger.Release, """
                Duck=C Jump=Space ReloadWeapon=R ToggleHeadLight=H SwitchHeadLight=LeftControl+H
                Nidnod=Mouse2 MumbleQuick=Y Recorder=M Slot0=Alpha0 Slot4=Alpha4 Slot5=Alpha5
                Slot6=Alpha6 Slot7=Alpha7 Slot8=Alpha8 Slot9=Alpha9
                """);
        bind(buttons, Trigger.Continuous, """
                LeanLockLeft=Q LeanLockRight=E Vaulting=Space StepLeft=LeftAlt+Q StepRight=LeftAlt+E
                BlindShootAbove=LeftAlt+W BlindShootRight=LeftAlt+S Shoot=Mouse0
                PushToTalk=K Interact=F MumbleDropdown=Y
                """);
        bind(buttons, Trigger.DoubleClick, """
                QuickReloadWeapon=R ForceAutoWeaponMode=B QuickSecondaryWeapon=Alpha1
                QuickKnife=U DropBackpack=Z Mumble=Y WatchTimerAndExits=O
                """);
        return new ControlProfile(buttons, Map.of(
                "MoveX", axis("D", "A"), "MoveY", axis("W", "S"), "LeanX", axis("LeftAlt+D", "LeftAlt+A"),
                "TurnX", axis("MouseXPlus", "MouseXMinus"), "LookX", axis("MouseXPlus", "MouseXMinus"),
                "TurnY", axis("MouseYMinus", "MouseYPlus"), "LookY", axis("MouseYMinus", "MouseYPlus")),
                300, .7, .5, false, false);
    }

    private static Axis axis(String pos, String neg) {
        return new Axis(List.of(new Pair(Chord.of(pos), Chord.of(neg))), false);
    }
    private static void bind(Map<String, Binding> map, Trigger trigger, String assignments) {
        for (String item : assignments.strip().split("\\s+")) {
            var fields = item.split("=", -1);
            if (map.putIfAbsent(fields[0], new Binding(trigger, List.of(Chord.of(fields[1])))) != null)
                throw new IllegalStateException("Duplicate action " + fields[0]);
        }
    }
}
