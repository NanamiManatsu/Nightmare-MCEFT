package io.github.nanamimanatsu.fieldprobe;

import com.mojang.logging.LogUtils;
import io.github.nanamimanatsu.mceft.storage.Scav.Action;
import io.github.nanamimanatsu.mceft.storage.StashService.Entry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.UUID;

import static io.github.nanamimanatsu.fieldprobe.TransferScreen.Control.*;
import static io.github.nanamimanatsu.fieldprobe.TransferWire.*;
import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.*;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE;

/** Use scaled item and button hit boxes. Forged or repeated messages exercise server-side rejection separately. */
final class TransferExercise {
    private final Path output;
    private final boolean first, sell;
    private int step;
    private Request last;
    private static final UUID BAG = CampaignTeams.BAG.value(), CELL = CampaignTeams.CELL.value();

    TransferExercise(Path output, String phase) {
        this.output = output;
        first = phase.equals("scav");
        sell = phase.equals("sort");
    }

    void sent(Request request) { last = request; }

    private static void check(boolean ok, String why) {
        if (!ok) throw new IllegalStateException("SCAV " + why);
    }

    private static void click(TransferScreen screen, Object control) {
        check(screen.click(control), "missing control " + control);
    }

    private static void intact(List<Entry> items) {
        check(items.stream().anyMatch(e -> e.id().equals(BAG) && e.container() == null)
                && items.stream().anyMatch(e -> e.id().equals(CELL) && BAG.equals(e.container()) && e.charge() == 72),
                "lost original or changed parent");
    }

    private void snapshot(Minecraft mc, String name) throws IOException {
        try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            image.writeToFile(output.resolve(name + ".png"));
        }
    }

    boolean step(Minecraft mc, TransferScreen screen) throws IOException {
        var p = screen.page();
        LogUtils.getLogger().info("SCAV view step={} revision={} active={} tray={} stash={} error={}",
                step, p.revision(), p.remaining().size(), p.tray().size(), p.stash().size(), p.error());
        if (first) return outgoing(mc, screen, p);
        switch (step++) {
            case 0 -> {
                check(p.revision()==1 && p.sorting() && p.quote()==null && p.stash().size()==6, "wrong restart state");
                intact(p.tray());
                snapshot(mc,"restored");
                screen.issue(new Request(p.ticket(),1,0,Op.CHANGE,UUID.randomUUID(),Action.TRANSFER,List.of(BAG),null));
            }
            case 1 -> {
                check(p.error()==VERSION_CHANGED && p.revision()==1, "accepted stale version");
                // Exercise the exact expired request, with only the envelope changed for this connection.
                var previous = output.resolveSibling("scav").resolve("interrupted.offer");
                var ids = Files.readAllLines(previous).stream().map(UUID::fromString).toList();
                check(ids.size()==3 && !ids.getFirst().equals(p.ticket()), "reused previous ticket");
                screen.issue(new Request(p.ticket(),2,1,Op.CHANGE,ids.get(1),Action.DESTROY_TRAY,List.of(BAG),ids.get(2)));
            }
            case 2 -> {
                check(p.error()==CONFIRM_REQUIRED && p.revision()==1, "accepted old confirmation");
                intact(p.tray());
                for (var item:p.stash()) click(screen,item.id());
            }
            case 3 -> click(screen,ROOM);
            case 4 -> {
                check(p.stash().isEmpty() && p.tray().size()==8, "wrong room");
                click(screen,BAG);
            }
            case 5 -> click(screen,MOVE);
            case 6 -> {
                check(p.stash().size()==2 && p.tray().size()==6 && p.revision()==3, "move did not include descendants");
                intact(p.stash());
                click(screen,ALL);
            }
            case 7 -> click(screen,DELETE);
            case 8 -> {
                check(p.quote().instances()==6 && p.quote().proceeds()==0, "wrong tray quote");
                snapshot(mc,"confirm-tray");
                screen.keyPressed(GLFW_KEY_ESCAPE,0,0);
            }
            case 9 -> {
                check(p.quote()==null && p.tray().size()==6 && p.revision()==3, "Esc committed a discard");
                click(screen,ALL);
            }
            case 10 -> click(screen,DELETE);
            case 11 -> click(screen,CONFIRM);
            case 12 -> {
                check(!p.sorting() && p.remaining().size()==4 && p.revision()==4, "tray not empty");
                intact(p.stash());
                snapshot(mc,"cleared");
                click(screen,DISCARD);
            }
            case 13 -> {
                check(p.quote().instances()==4 && p.quote().proceeds()==0, "stash included in discard");
                click(screen,CANCEL);
            }
            case 14 -> {
                check(p.quote()==null && p.revision()==4 && p.remaining().size()==4, "cancel lost items");
                click(screen,sell ? SELL : DISCARD);
            }
            case 15 -> {
                check(p.quote().instances()==4 && p.quote().proceeds()==(sell ? 4 : 0), "wrong remaining price");
                snapshot(mc,"confirm-rest");
                click(screen,CONFIRM);
            }
            case 16 -> {
                check(p.done() && p.revision()==5 && p.payment()==(sell ? 4 : 0) && !p.paid(), "terminal state");
                intact(p.stash());
                screen.issue(last.repeat(p.serial()+1,last.confirmation()));
            }
            case 17 -> {
                check(p.error()==null && p.done() && p.revision()==5, "repeated sale");
                if (!sell) {
                    snapshot(mc,"done");
                    click(screen,FINISH);
                    step=21;
                } else {
                    snapshot(mc,"payment");
                    click(screen,COLLECT);
                }
            }
            case 18 -> {
                check(p.paid() && p.payment()==4, "payment missing");
                screen.issue(last.repeat(p.serial()+1,null));
            }
            case 19 -> {
                check(p.error()==null && p.paid() && p.payment()==4 && !screen.click(COLLECT), "duplicate payment");
                snapshot(mc,"done");
            }
            case 20 -> click(screen,FINISH);
            case 21 -> {
                check(p.closing() && p.done() && p.stash().size()==2 && p.paid()==sell, "early close");
                return true;
            }
            default -> throw new IllegalStateException("Extra transfer action");
        }
        return false;
    }

    private boolean outgoing(Minecraft mc, TransferScreen screen, Page p) throws IOException {
        switch (step++) {
            case 0 -> {
                check(p.remaining().size()==6 && p.stash().size()==6 && !p.sorting(), "bad initial loadout");
                intact(p.remaining());
                snapshot(mc,"transfer");
                click(screen,BAG);
            }
            case 1 -> click(screen,MOVE);
            case 2 -> {
                check(p.sorting() && p.revision()==1 && p.tray().size()==2 && p.remaining().size()==4, "bypassed tray");
                intact(p.tray());
                snapshot(mc,"overflow");
                screen.keyPressed(GLFW_KEY_ESCAPE,0,0);
                mc.setScreen(new InventoryScreen(mc.player));
                check(mc.screen==screen && !screen.click(SELL) && !screen.click(DISCARD), "opened another screen");
                screen.issue(new Request(p.ticket(),p.serial()+1,1,Op.FINISH,null,null,List.of(),null));
            }
            case 3 -> {
                check(p.error()==SORT_REQUIRED && !p.closing(), "host allowed early exit");
                click(screen,BAG);
            }
            case 4 -> click(screen,MOVE);
            case 5 -> {
                check(p.error()==NO_ROOM && p.revision()==1 && p.stash().size()==6, "partial store");
                intact(p.tray());
                snapshot(mc,"no-room");
                click(screen,BAG);
            }
            case 6 -> click(screen,DELETE);
            case 7 -> {
                check(p.quote().instances()==2 && !p.closing(), "pack did not own its contents");
                Files.write(output.resolve("interrupted.offer"), List.of(p.ticket().toString(),
                        last.request().toString(),p.quote().token().toString()), StandardOpenOption.CREATE_NEW);
                snapshot(mc,"interrupted");
                return true;
            }
            default -> throw new IllegalStateException("Extra first visit");
        }
        return false;
    }
}
