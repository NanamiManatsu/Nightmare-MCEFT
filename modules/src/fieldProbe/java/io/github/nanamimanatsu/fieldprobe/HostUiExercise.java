package io.github.nanamimanatsu.fieldprobe;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.common.NeoForge;

import java.util.EnumMap;
import java.util.List;

/** Only the local single-guest harness probes these screens. No messages, commands or trial actions. */
final class HostUiExercise {
    private record Host(int frames, int labels) {}
    private final EnumMap<FieldHud, Host> first = new EnumMap<>(FieldHud.class);
    private final EnumMap<FieldHud, Host> entry = new EnumMap<>(FieldHud.class);
    private final EnumMap<FieldHud, Host> last = new EnumMap<>(FieldHud.class);
    private int probes;
    private int samples, bag;
    private boolean fieldFlight;
    private double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY;
    private final StringBuilder effects = new StringBuilder();

    // Use the installed mod's public screen constructors without adding dependencies to the project.
    private static Screen panel(FieldHud hud) {
        try {
            var type = Class.forName(hud.panel).asSubclass(Screen.class);
            if (hud == FieldHud.MAGIC)
                return type.getConstructor(List.class).newInstance(List.of());
            var data = Class.forName("com.majotrial.network.PanelDataPayload");
            var sample = data.getConstructor(String.class, String.class, int.class, int.class, int.class,
                    String.class, int.class).newInstance("", "", 0, 0, 0, "idle", 0);
            return type.getConstructor(data).newInstance(sample);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Check current host panel signature for " + hud, e);
        }
    }

    void sample(Minecraft mc, double x) {
        if (!FieldHud.CHECK_EFFECTS) return;
        fieldFlight |= mc.player.mayFly() || mc.player.getAbilities().flying;
        if (!FieldNavigation.inField() || fieldFlight)
            throw new IllegalStateException("C34 external flight in the field");
        if (mc.screen instanceof PaperScreen) bag++;
        samples++;
        minX = Math.min(minX, x);
        maxX = Math.max(maxX, x);
    }

    String effects() { return effects.toString().stripTrailing(); }

    void host(Minecraft mc, boolean after) {
        if (FieldHud.CHECK_EFFECTS) {
            if (!FieldHud.MAGIC.transformed || !mc.player.mayFly() || mc.player.getAbilities().flying)
                throw new IllegalStateException("C34 missing home identity or flight permission, after=" + after);
            if (after) {
                if (bag == 0 || samples <= bag || !(maxX - minX > 10))
                    throw new IllegalStateException("C34 missing crossing or bag samples");
                effects.append("field\t").append(fieldFlight).append('\t').append(samples).append('\t').append(bag)
                        .append('\t').append(minX).append('\t').append(maxX).append('\n');
            }
            effects.append(after ? "after" : "before").append('\t').append(mc.player.mayFly())
                    .append('\t').append(FieldHud.MAGIC.transformed).append('\n');
        }
        for (var hud : FieldHud.values()) {
            if (!ModList.get().isLoaded(hud.mod)) continue;
            // Never open the console on behalf of a host player. Exercise the event boundary only.
            var screen = panel(hud);
            var event = new ScreenEvent.Opening(mc.screen, screen);
            if (NeoForge.EVENT_BUS.post(event).isCanceled() || event.getNewScreen() != screen)
                throw new IllegalStateException("Host panel unavailable " + hud);
            (after ? last : first).put(hud, new Host(hud.outside, hud.hostLabels));
        }
    }

    void field(Minecraft mc) {
        if (!FieldNavigation.inField()) throw new IllegalStateException("Wrong scene for panel probe");
        var previous = mc.screen;
        for (var hud : first.keySet()) {
            entry.putIfAbsent(hud, new Host(hud.outside, hud.hostLabels));
            int denied = hud.deniedPanels;
            mc.setScreen(panel(hud));
            if (mc.screen != previous || hud.deniedPanels != denied + 1)
                throw new IllegalStateException("Host panel displaced field controls " + hud);
        }
        probes++;
    }

    String verify() {
        if (probes == 0 || !entry.keySet().equals(first.keySet()) || !last.keySet().equals(first.keySet()))
            throw new IllegalStateException("Incomplete host UI trial");
        if (first.isEmpty()) return "ABSENT";
        var lines = new StringBuilder();
        for (var hud : first.keySet()) {
            var before = first.get(hud);
            var during = entry.get(hud);
            var after = last.get(hud);
            int resumed = after.frames - during.frames;
            int labels = after.labels - during.labels;
            if (before.frames == 0 || hud.blocked == 0 || resumed <= 0 || hud.fieldLabels != 0
                    || hud == FieldHud.MAGIC && (before.labels == 0 || labels <= 0))
                throw new IllegalStateException("Overlay not isolated " + hud + " " + before + "/" + during + "/" + after);
            lines.append(hud).append('\t').append(before.frames).append('\t').append(hud.blocked)
                    .append('\t').append(resumed).append('\t').append(before.labels)
                    .append('\t').append(hud.fieldLabels).append('\t').append(labels)
                    .append('\t').append(probes).append('\n');
        }
        return lines.toString().stripTrailing();
    }
}
