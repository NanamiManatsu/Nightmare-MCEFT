package io.github.nanamimanatsu.fieldprobe;

import com.mojang.brigadier.CommandDispatcher;
import io.github.nanamimanatsu.mceft.storage.Admission;
import io.github.nanamimanatsu.mceft.storage.AdmissionStore;
import io.github.nanamimanatsu.mceft.storage.FieldRun;
import io.github.nanamimanatsu.mceft.storage.Maintenance;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.network.chat.Component;

import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.function.Supplier;

import static io.github.nanamimanatsu.fieldprobe.FieldProbe.*;
import static net.minecraft.commands.Commands.*;

/** Operator commands on the isolated development server. No stop event invokes these. */
final class MaintenanceCommands {
    private static final String ROOT = "mceftmaintenance";
    private final Supplier<AdmissionStore> store;
    private final Supplier<PeerHost> peers;

    MaintenanceCommands(Supplier<AdmissionStore> store, Supplier<PeerHost> peers) {
        this.store = store;
        this.peers = peers;
    }

    void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(literal(ROOT).requires(source -> source.hasPermission(4))
                .then(literal("status").executes(c -> handle(c.getSource(), null, false)))
                .then(literal("announce")
                        .executes(c -> handle(c.getSource(), UUID.randomUUID(), false))
                        .then(argument("id", UuidArgument.uuid())
                                .executes(c -> handle(c.getSource(), UuidArgument.getUuid(c, "id"), false))))
                .then(literal("reopen").then(argument("id", UuidArgument.uuid())
                        .executes(c -> handle(c.getSource(), UuidArgument.getUuid(c, "id"), true)))));
    }

    private int handle(CommandSourceStack source, UUID notice, boolean reopen) {
        if (!(peers.get() instanceof PeerHost.Live host) || store.get() == null || !source.getServer().isSameThread()) {
            source.sendFailure(Component.literal("战局服务尚未就绪"));
            return 0;
        }
        var service = store.get().maintenance();
        try {
            if (notice == null) {
                var active = await(service.active());
                source.sendSuccess(() -> Component.literal(active.map(MaintenanceCommands::summary)
                        .orElse("当前没有维护公告")), false);
                return 1;
            }
            if (!reopen && !host.running()) {
                source.sendFailure(Component.literal("试验场需要在战局运行期间发布维护公告"));
                return 0;
            }
            var window = await(reopen ? service.reopen(notice) : service.announce(notice));
            if (!window.lifted()) host.refreshMaintenance();
            source.sendSuccess(() -> Component.literal(summary(window)), false);
            return 1;
        } catch (CompletionException ex) {
            if (!(ex.getCause() instanceof Admission.Rejected rejected)) throw ex;
            String reason = switch (rejected.reason()) {
                case FIELD_BUSY -> "目标战局尚未全部结束";
                case NOT_READY -> "找不到此维护编号";
                case MAINTENANCE -> "已有生效的维护公告，请用 status 查询";
                default -> throw ex;
            };
            source.sendFailure(Component.literal(reason));
            return 0;
        }
    }

    private static String summary(Maintenance.Window window) {
        return (window.lifted() ? "已解除维护 " : "维护已生效 ") + window.notice()
                + "，涉及 " + window.targets().size() + " 场战局";
    }

    static FieldRun refresh(TrialGround site, FieldRun current) {
        if (current == null || current.phase() != FieldRun.Phase.RUNNING) return current;
        var updated = site.read();
        check(updated.key().equals(current.key()) && updated.maintenance()
                && updated.scene().equals(current.scene()), "wrong maintenance target");
        return updated;
    }
}
