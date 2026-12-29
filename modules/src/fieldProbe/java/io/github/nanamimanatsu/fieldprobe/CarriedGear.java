package io.github.nanamimanatsu.fieldprobe;

import com.google.gson.Gson;
import io.github.nanamimanatsu.mceft.domain.Parent;
import io.github.nanamimanatsu.mceft.domain.Placement;
import io.github.nanamimanatsu.mceft.storage.Admission.InRaid;
import io.github.nanamimanatsu.mceft.storage.QuickSlots;
import io.github.nanamimanatsu.mceft.storage.StashService;
import io.github.nanamimanatsu.mceft.storage.StashService.Entry;
import io.github.nanamimanatsu.mceft.storage.StashService.View;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.HashMap;
import java.util.HashSet;
import java.util.UUID;

/** Server -> current controller only, once per carried revision. No lobby session or world loot. */
record CarriedGear(View view) implements CustomPacketPayload {
    private static final Gson JSON = new Gson();
    static final int LIMIT = 128 * 1024;
    static final Type<CarriedGear> TYPE = new Type<>(ResourceLocation.parse("mceft_fields:carried"));
    static final StreamCodec<FriendlyByteBuf, CarriedGear> CODEC = StreamCodec.of(
            (b,m) -> b.writeUtf(JSON.toJson(m.view),LIMIT),
            b -> new CarriedGear(JSON.fromJson(b.readUtf(LIMIT),View.class)));

    CarriedGear {
        if (view.session()==null || view.version()<0 || view.items().size()>128 || !view.layout().grids().isEmpty())
            throw new IllegalArgumentException("Invalid carried revision");
        var slots=new HashSet<String>();
        var reachable=new HashSet<UUID>();
        var byId=new HashMap<UUID,Entry>();
        for (var entry:view.items()) {
            if (entry.id()==null || byId.put(entry.id(),entry)!=null) throw new IllegalArgumentException("Repeated item");
            var template=entry.template();
            if (entry.quantity()<1 || entry.quantity()>template.maxStack() || entry.charge() < -1 || entry.charge()>100
                    || entry.remaining()<0 || entry.remaining()>template.capacity()
                    || entry.durability()<0 || entry.durability()>template.maxDurability())
                throw new IllegalArgumentException("Invalid carried item");
            if (entry.container()==null) {
                if (entry.slot()==null || entry.grid()!=null || !view.layout().slots().contains(entry.slot())
                        || !entry.slot().equals(StashService.equipmentSlot(entry.template())) || !slots.add(entry.slot()))
                    throw new IllegalArgumentException("Not an equipped root");
                reachable.add(entry.id());
            } else if (entry.slot()!=null || entry.grid()==null) {
                throw new IllegalArgumentException("Not a carried grid item");
            }
        }
        if (!view.quickSlots().equals(preset(view.items())))
            throw new IllegalArgumentException("Invalid field quick slots");
        int before;
        do {
            before=reachable.size();
            for (var e:view.items()) if (reachable.contains(e.container())) reachable.add(e.id());
        } while (before<reachable.size());
        if (byId.size()!=reachable.size()) throw new IllegalArgumentException("Unattached carried item");
        for (var e:view.items()) {
            if (e.container()==null) continue;
            var grid=e.grid();
            var space=byId.get(e.container()).template().layout().grids().get(grid.name());
            var size=e.template().footprint(grid.rotation());
            if (space==null || grid.x()>space.width()-size.width() || grid.y()>space.height()-size.height())
                throw new IllegalArgumentException("Outside carried container");
        }
    }

    private static QuickSlots preset(java.util.List<Entry> items) {
        for (var entry : items) {
            if (NavigationLoadout.NEEDLE.value().equals(entry.id()) && entry.template().revision() == 1
                    && entry.template().key().equals("mceft:field_compass"))
                return QuickSlots.EMPTY.put(NavigationLoadout.SLOT,entry.id());
        }
        return QuickSlots.EMPTY;
    }

    static CarriedGear from(InRaid raid,UUID raidId,UUID actor,UUID token) {
        var stock=raid.carried();
        if (!actor.equals(raid.receipt().participation()) || !raidId.equals(raid.receipt().raid())
                || !stock.id().equals(raid.receipt().carried()) || stock.id().equals(raid.receipt().ground()))
            throw new IllegalArgumentException("Wrong equipment owner");
        var items=entries(stock);
        // In particular, the persistent stash root and its layout are never sent.
        var slots=new io.github.nanamimanatsu.mceft.domain.Layout(java.util.Map.of(),stock.layout().slots());
        return new CarriedGear(new View(token,stock.version(),slots,items,preset(items)));
    }

    static java.util.List<Entry> entries(io.github.nanamimanatsu.mceft.storage.Admission.Stock stock) {
        return stock.entries().stream().map(entry -> {
            var item=entry.item();
            var p=entry.placement();
            if (p.parent() instanceof Parent.RootId id && !stock.id().equals(id))
                throw new IllegalArgumentException("Foreign grid");
            return new Entry(item.id().value(),item.template(),item.quantity(),item.chargePercent().orElse(-1),
                    p.parent() instanceof Parent.ItemId id ? id.value():null,
                    p.position() instanceof Placement.Grid grid ? grid:null,
                    p.position() instanceof Placement.Slot slot ? slot.name():null,item.remaining(),item.durability());
        }).toList();
    }

    boolean accepts(PeerProtocol.Bind binding, View previous) {
        return binding!=null && binding.token().equals(view.session())
                && (previous==null || !previous.session().equals(binding.token()) || view.version()>previous.version());
    }

    @Override public Type<CarriedGear> type() { return TYPE; }
}
