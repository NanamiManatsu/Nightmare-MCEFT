package io.github.nanamimanatsu.fieldprobe;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static io.github.nanamimanatsu.fieldprobe.ReturnScreen.Control.*;
import static io.github.nanamimanatsu.fieldprobe.ReturnWire.*;
import static io.github.nanamimanatsu.fieldprobe.TransferScreen.Control.*;
import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.*;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE;

/** Screenshots require three rendered frames per step. Never operate the original pack or a real account. */
final class ReturnExercise {
    private static final UUID CELL = CampaignTeams.CELL.value(), BAG = CampaignTeams.BAG.value();
    private final Path directory;
    private final boolean resume, direct;
    private int step;
    private UUID cancelled;

    ReturnExercise(Path directory, String phase) {
        this.directory = directory;
        resume = phase.equals("reclaim");
        direct = phase.equals("postal");
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new IllegalStateException("Mail " + what);
    }

    private static void click(Screen screen, Object control) {
        boolean ok = screen instanceof ReturnScreen mail ? mail.click(control) : ((TransferScreen) screen).click(control);
        check(ok, "missing control " + control);
    }

    private void frame(Minecraft mc, String name) throws IOException {
        try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            image.writeToFile(directory.resolve(name + ".png"));
        }
    }

    boolean step(Minecraft mc, Screen active) throws IOException {
        LogUtils.getLogger().info("Mail step={} screen={}", step, active.getClass().getSimpleName());
        if (resume) return recover(mc, active);
        if (step == 10 && !direct) {
            var tray = (TransferScreen) active;
            intact(tray.page());
            frame(mc, "pending");
            return true;
        }
        var screen = (ReturnScreen) active;
        var page = screen.page();
        var d = page.letter();
        switch (step++) {
            case 0 -> {
                check(page.count()==1 && d.expires()-page.now()==1 && d.claimed()==0 && d.items().size()==2
                        && d.items().stream().anyMatch(i -> i.id().equals(CELL) && i.charge()==72), "wrong delivery");
                frame(mc, "letter");
                screen.issue(new Input(page.ticket(), 1, Op.PREVIEW, 0, UUID.randomUUID(), List.of(BAG)));
            }
            case 1 -> {
                check(page.error()==FORBIDDEN && d.items().size()==2, "foreign batch accepted");
                click(screen, SELECT);
            }
            case 2 -> click(screen, PREVIEW);
            case 3 -> {
                check(page.offer().stored()==(direct ? 1 : 0) && page.offer().overflow()==(direct ? 1 : 2),
                        "wrong placement estimate");
                cancelled = page.offer().token();
                frame(mc, "preview");
                screen.keyPressed(GLFW_KEY_ESCAPE, 0, 0);
            }
            case 4 -> {
                check(page.offer()==null && d.items().size()==2, "cancel moved an item");
                screen.issue(new Input(page.ticket(), page.serial()+1, Op.CONFIRM, 0, cancelled, List.of()));
            }
            case 5 -> {
                check(page.error()==CONFIRM_REQUIRED && d.items().size()==2, "replayed cancelled offer");
                click(screen, REFRESH);
            }
            case 6 -> {
                check(page.error()==null && d.expires()-page.now()==1, "extended deadline");
                click(screen, CELL);
            }
            case 7 -> click(screen, PREVIEW);
            case 8 -> {
                check(page.offer().stored()==(direct ? 1 : 0) && page.offer().overflow()==(direct ? 0 : 1),
                        "wrong individual estimate");
                frame(mc, "selected");
            }
            case 9 -> click(screen, ReturnScreen.Control.CONFIRM);
            case 10 -> {
                check(page.stored()==1 && d.claimed()==1 && d.items().size()==1 && d.items().getFirst().id().equals(BAG),
                        "attachment reappeared");
                frame(mc, "partial");
                click(screen, BAG);
            }
            case 11 -> click(screen, PREVIEW);
            case 12 -> {
                check(page.offer().overflow()==1, "unexpected free grid");
                click(screen, ReturnScreen.Control.CONFIRM);
            }
            case 13 -> {
                check(page.error()==EXPIRED && d.expired()==1 && d.items().isEmpty() && d.claimed()==1
                        && page.now()==d.expires() && !screen.click(PREVIEW), "late confirmation approved");
                frame(mc, "expired");
                click(screen, CLOSE);
            }
            case 14 -> {
                check(page.closed(), "did not close");
                return true;
            }
            default -> throw new AssertionError("extra delivery step");
        }
        return false;
    }

    private static void intact(TransferWire.Page p) {
        check(p.sorting() && p.remaining().isEmpty() && p.revision()==1 && p.tray().size()==1
                && p.tray().getFirst().id().equals(CELL) && p.tray().getFirst().charge()==72
                && p.tray().getFirst().container()==null && p.stash().size()==6, "wrong overflow");
    }

    private boolean recover(Minecraft mc, Screen active) throws IOException {
        if (step>=12) {
            var screen = (ReturnScreen) active;
            var page = screen.page();
            check(page.now()==page.letter().expires() && page.letter().expired()==1
                    && page.letter().claimed()==1 && page.letter().items().isEmpty(), "wrong post-expiry state");
            if (page.closed()) return true;
            frame(mc, "reopened");
            click(screen, CLOSE);
            return false;
        }
        var tray = (TransferScreen) active;
        var p = tray.page();
        switch (step++) {
            case 0 -> {
                intact(p);
                frame(mc, "restored");
                tray.keyPressed(GLFW_KEY_ESCAPE, 0, 0);
                mc.setScreen(new InventoryScreen(mc.player));
                check(mc.screen==tray && !tray.click(SELL) && !tray.click(DISCARD), "wrong ownership");
                tray.issue(new TransferWire.Request(p.ticket(), 1, 1, TransferWire.Op.FINISH, null, null, List.of(), null));
            }
            case 1 -> {
                check(p.error()==SORT_REQUIRED && !p.closing(), "skipped sorting");
                tray.issue(new TransferWire.Request(p.ticket(), 2, 1, TransferWire.Op.COLLECT, null, null, List.of(), null));
            }
            case 2 -> {
                check(p.error()==FORBIDDEN && p.payment()==0, "SCAV collection allowed");
                for (var item : p.stash()) click(tray, item.id());
            }
            case 3 -> click(tray, ROOM);
            case 4 -> {
                check(p.stash().isEmpty() && p.tray().size()==7, "could not make room");
                click(tray, CELL);
            }
            case 5 -> click(tray, MOVE);
            case 6 -> {
                check(p.stash().size()==1 && p.stash().getFirst().id().equals(CELL)
                        && p.stash().getFirst().charge()==72, "stored different item");
                frame(mc, "cell");
                click(tray, ALL);
            }
            case 7 -> click(tray, DELETE);
            case 8 -> {
                check(p.quote().instances()==6, "discard includes the battery");
                click(tray, TransferScreen.Control.CONFIRM);
            }
            case 9 -> {
                check(p.done() && p.revision()==4 && p.payment()==0 && !tray.click(COLLECT), "incorrect final tray");
                frame(mc, "sorted");
            }
            case 10 -> check(p.stash().size()==1, "lost cell after expiry");
            case 11 -> click(tray, FINISH);
            default -> throw new AssertionError("extra recovery step");
        }
        return false;
    }
}
