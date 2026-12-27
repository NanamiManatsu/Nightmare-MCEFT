package io.github.nanamimanatsu.mceft.motion;

import java.util.*;
import java.util.function.Consumer;
import java.util.function.Predicate;

import static io.github.nanamimanatsu.mceft.motion.ControlProfile.*;

/** Device edges in monotonic milliseconds. No polling, key repeats or implicit replay after focus changes. */
public final class ControlRouter {
    public enum Phase { START, END, FIRE, CANCEL }
    public record Signal(long id, String name, Phase phase, long pressed, long time) {
        public long elapsed() { return time - pressed; }
    }

    private record Group(Chord keys, Map<Trigger, String> actions) {}
    private record Press(long id, long time) {}
    private record Pending(long due, Press first, String single, boolean released) {}

    private final Map<String, List<Group>> groups = new HashMap<>();
    private final Map<String, Press> down = new LinkedHashMap<>();
    private final Map<Group, Press> active = new LinkedHashMap<>();
    private final Map<Group, Pending> pending = new LinkedHashMap<>();
    private final Set<String> ignored = new HashSet<>();
    private final Consumer<Signal> send;
    private long serial;
    private ControlProfile profile;

    public ControlRouter(ControlProfile profile, Predicate<String> enabled, Consumer<Signal> send) {
        this.send = send;
        select(profile, enabled);
    }

    public void select(ControlProfile profile, Predicate<String> enabled) {
        interrupt();
        this.profile = profile;
        groups.clear();
        var grouped = new LinkedHashMap<Chord, Map<Trigger, String>>();
        profile.buttons().forEach((name, binding) -> {
            if (enabled.test(name)) for (var combo : binding.options()) {
                var actions = grouped.computeIfAbsent(combo, c -> new EnumMap<>(Trigger.class));
                String prior = actions.putIfAbsent(binding.trigger(), name);
                if (prior != null) throw new IllegalArgumentException("Overlapping controls " + name + " / " + prior);
            }
        });
        grouped.forEach((combo, actions) -> {
            var g = new Group(combo, actions);
            for (String key : combo.keys()) groups.computeIfAbsent(key, k -> new ArrayList<>()).add(g);
        });
    }

    public void interrupt() {
        ignored.addAll(down.keySet());
        down.clear();
        active.clear();
        pending.clear();
    }

    public void quarantine(String key) { ignored.add(key); }
    public boolean down(String key) { return down.containsKey(key); }
    public int axis(String name) { return profile.axes().get(name).value(down.keySet()); }
    public boolean matches(String name) {
        return profile.buttons().get(name).options().stream().anyMatch(c -> c.fits(down.keySet()));
    }

    /** Resolve equal-size scroll modifiers by the most recent physical edge, including sub-tick edges. */
    private long rank(Group group, String edge) {
        long newest = 0;
        for (var k : group.keys.keys()) if (!k.equals(edge)) newest = Math.max(newest, down.get(k).id);
        return ((long) group.keys.keys().size() << 48) | newest;
    }

    private boolean subset(Group candidate, Group other) {
        return other.keys.keys().size() > candidate.keys.keys().size()
                && other.keys.keys().containsAll(candidate.keys.keys());
    }

    public void press(String edge, long now) {
        advance(now);
        if (ignored.contains(edge) || down.containsKey(edge)) return;
        var press = new Press(++serial, now);
        down.put(edge, press);
        var candidates = groups.getOrDefault(edge, List.of());
        Group winner = null;
        long best = -1;
        for (var g : candidates) if (g.keys.fits(down.keySet())) {
            long rank = rank(g, edge);
            if (rank > best) { best = rank; winner = g; }
        }
        if (winner == null) return;
        // Only claim constituents of complete chords. Partial combinations cannot eat a normal tap.
        // With C+R+wheel both attempted modifiers are consumed even though only one receives the notch.
        if (winner.keys.keys().size() > 1) for (var g : candidates) {
            if (g.keys.keys().size() > 1 && g.keys.fits(down.keySet())) cancelSubsets(g, now);
        }
        var actions = winner.actions;
        if (actions.containsKey(Trigger.DoubleClick)) {
            var first = pending.remove(winner);
            if (first != null && first.released) {
                emit(press, actions.get(Trigger.DoubleClick), Phase.FIRE, now);
                return;
            }
            pending.put(winner, new Pending(now + profile.doubleClickMs(), press,
                    actions.getOrDefault(Trigger.Release, actions.get(Trigger.Press)), false));
        } else {
            emit(press, actions.get(Trigger.Press), Phase.FIRE, now);
        }
        active.put(winner, press);
        emit(press, actions.get(Trigger.Continuous), Phase.START, now);
    }

    /** A high resolution wheel event consumes the modifier even before it reaches one notch. */
    public void partial(String key, long now) {
        for (Group group : groups.getOrDefault(key, List.of())) {
            if (group.keys.keys().size() <= 1) continue;
            if (group.keys.keys().stream().allMatch(k -> k.equals(key) || down.containsKey(k)))
                cancelSubsets(group, now);
        }
    }

    private void cancelSubsets(Group winner, long now) {
        var it = active.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            Group g = entry.getKey();
            if (!subset(g, winner)) continue;
            it.remove();
            pending.remove(g);
            for (var name : g.actions.values()) emit(entry.getValue(), name, Phase.CANCEL, now);
        }
    }

    public void release(String edge, long now) {
        advance(now);
        ignored.remove(edge);
        if (down.remove(edge) == null) return;
        var it = active.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            Group group = entry.getKey();
            if (!group.keys.keys().contains(edge)) continue;
            it.remove();
            var press = entry.getValue();
            Pending first = pending.get(group);
            if (first != null) {
                pending.put(group, new Pending(first.due, first.first, first.single, true));
            } else {
                // Jump must see the original press and duration before EndVault clears that state.
                emit(press, group.actions.get(Trigger.Release), Phase.FIRE, now);
            }
            emit(press, group.actions.get(Trigger.Continuous), Phase.END, now);
        }
    }

    public void advance(long now) {
        var it = pending.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            var first = entry.getValue();
            if (now < first.due) continue;
            it.remove();
            if (first.released || !entry.getKey().actions.containsKey(Trigger.Release))
                emit(first.first, first.single, Phase.FIRE, first.due);
        }
    }

    private void emit(Press press, String name, Phase phase, long now) {
        if (name != null) send.accept(new Signal(press.id, name, phase, press.time, now));
    }

    /** Release the non-modifier half of a held axis before it could resume as movement. */
    public void releaseAxisModifier(String axis, String key) {
        for (Pair pair : profile.axes().get(axis).pairs()) {
            for (var combo : List.of(pair.positive(), pair.negative())) {
                if (!combo.keys().contains(key) || !combo.fits(down.keySet())) continue;
                for (String other : combo.keys()) if (!other.equals(key) && isDirection(other)) {
                    ignored.add(other);
                    down.remove(other);
                }
            }
        }
    }

    private boolean isDirection(String key) {
        for (String name : List.of("MoveX", "MoveY")) {
            for (Pair p : profile.axes().get(name).pairs()) {
                if (p.positive().keys().contains(key) || p.negative().keys().contains(key)) return true;
            }
        }
        return false;
    }
}
