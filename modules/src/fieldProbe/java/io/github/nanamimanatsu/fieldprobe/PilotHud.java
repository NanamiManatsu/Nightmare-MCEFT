package io.github.nanamimanatsu.fieldprobe;

import io.github.nanamimanatsu.mceft.TrailHud;
import io.github.nanamimanatsu.mceft.MaintenanceHud;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.minecraft.client.Minecraft;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.common.NeoForge;

import java.util.function.Supplier;
import java.util.Set;
import java.util.HashSet;
import net.minecraft.resources.ResourceLocation;
import static net.neoforged.neoforge.client.gui.VanillaGuiLayers.*;

final class PilotHud {
    // Optional named layers, never patch the model renderer or edit the host's configuration.
    private static final Set<ResourceLocation> PLAYER_LAYERS = Set.of(
            ResourceLocation.parse("yes_steve_model:ysm_extra_player"),
            ResourceLocation.parse("yes_steve_model:ysm_loading_state"),
            ResourceLocation.parse("yes_steve_model:ysm_debug_info"));
    private final Set<ResourceLocation> hidden = new HashSet<>(), restored = new HashSet<>();
    private boolean leaked;
    private final TrailHud gauges = new TrailHud();
    private final MaintenanceHud warning = new MaintenanceHud();
    private final MaintenanceNotice.Clock maintenance = new MaintenanceNotice.Clock();
    private final Supplier<PeerProtocol.Bind> binding;
    private final Supplier<PeerProtocol.Update> updates;
    private long first, last, resumed;
    private int received;

    PilotHud(IEventBus bus, Supplier<PeerProtocol.Bind> binding, Supplier<PeerProtocol.Update> updates) {
        this.binding = binding;
        this.updates = updates;
        bus.addListener((RegisterPayloadHandlersEvent event) -> MaintenanceNotice.register(event, notice -> {
            received++;
            maintenance.receive(notice, binding.get(), updates.get());
        }));
        NeoForge.EVENT_BUS.addListener(this::beforeLayer);
        NeoForge.EVENT_BUS.addListener(this::afterLayer);
        NeoForge.EVENT_BUS.addListener(this::draw);
    }

    private void beforeLayer(RenderGuiLayerEvent.Pre event) {
        if (!active()) return;
        TrailHud.hide(event, true);
        if (PLAYER_LAYERS.contains(event.getName())) event.setCanceled(true);
        if (event.isCanceled()) hidden.add(event.getName());
    }

    private void afterLayer(RenderGuiLayerEvent.Post event) {
        if (FieldNavigation.inField()) {
            if (hidden.contains(event.getName()) && active()) leaked = true;
        } else if (hidden.contains(event.getName())) {
            restored.add(event.getName());
        }
    }

    String evidence() {
        if (leaked || !hidden.containsAll(Set.of(CROSSHAIR, HOTBAR, PLAYER_HEALTH, FOOD_LEVEL)) || !restored.containsAll(hidden))
            throw new IllegalStateException("Unexpected layer change " + hidden + " -> " + restored);
        return hidden.stream().map(Object::toString).sorted()
                .collect(java.util.stream.Collectors.joining("\n")) + "\n";
    }

    void clear() {
        gauges.clear();
        maintenance.clear();
        warning.clear();
    }

    String maintenanceEvidence() {
        return first + "\t" + last + "\t" + maintenance.remaining(binding.get(), updates.get())
                + "\t" + received + "\t" + resumed;
    }

    private boolean active() {
        return FieldPilot.local != null && Minecraft.getInstance().player == FieldPilot.local && FieldNavigation.inField();
    }

    private void draw(RenderGuiEvent.Post event) {
        var view = updates.get();
        if (view == null || !active()) return;
        var bars = view.gauges();
        gauges.draw(event.getGuiGraphics(), view.height(), bars.prone(), bars.sprint(), bars.pace(),
                view.stamina(), bars.capacity(), bars.hands(), bars.handsCapacity(),
                view.exitMs() < 0 ? -1 : Math.max(0, 10_000 - view.exitMs()));
        var bind = binding.get();
        if (bind == null || !bind.dimension().equals(Minecraft.getInstance().level.dimension().location().toString())) return;
        long left = maintenance.remaining(bind, view);
        if (warning.draw(event.getGuiGraphics(), left)) {
            if (view.cue() == PeerProtocol.Cue.RESUME && resumed == 0) resumed = left;
            if (first == 0) first = left;
            last = left;
        }
    }
}
