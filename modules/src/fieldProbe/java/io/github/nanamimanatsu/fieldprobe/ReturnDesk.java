package io.github.nanamimanatsu.fieldprobe;

import io.github.nanamimanatsu.mceft.domain.Parent.ItemId;
import io.github.nanamimanatsu.mceft.storage.Admission;
import io.github.nanamimanatsu.mceft.storage.AdmissionStore;
import io.github.nanamimanatsu.mceft.storage.Insurance;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.util.*;
import java.util.concurrent.CompletionException;

import static io.github.nanamimanatsu.fieldprobe.FieldProbe.await;
import static io.github.nanamimanatsu.fieldprobe.ReturnWire.*;
import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.*;

/** An offer belongs to this connection, the selected batch and an exact list of originals. */
final class ReturnDesk {
    private final AdmissionStore store;
    private final AdmissionStore.Session session;
    private Page page;
    private Input previous;
    private Insurance.Estimate estimate;
    private TransferDesk tray;

    ReturnDesk(AdmissionStore store, AdmissionStore.Session session) {
        this.store = store;
        this.session = session;
        if (await(store.scavs().pending(session)).isPresent()) tray = new TransferDesk(store, session, true);
        else page = read(0, 0, null, 0, null, false);
    }

    CustomPacketPayload current() { return tray == null ? page : tray.current(); }

    CustomPacketPayload sort(TransferWire.Request message) {
        if (tray == null) return null;
        var result = tray.accept(message);
        if (result == null || !result.closing()) return result;
        // A new envelope prevents delayed confirmations from the previous visit reaching the inbox.
        tray = null;
        previous = null;
        page = read(0, 0, null, 0, null, false);
        return page;
    }

    CustomPacketPayload accept(Input input) {
        if (input.equals(previous)) return current();
        if (tray != null || page.closed() || !page.ticket().equals(input.ticket())
                || input.serial() != page.serial() + 1) return null;
        previous = input;
        var old = estimate;
        estimate = null;
        int index = page.index(), stored = 0;
        Offer offer = null;
        Admission.Reason error = null;
        try {
            switch (input.op()) {
                case BROWSE -> index = input.index();
                case PREVIEW -> {
                    var letter = page.letter();
                    if (letter == null || !letter.batch().equals(input.reference())) error = FORBIDDEN;
                    else if (!letter.items().stream().map(Piece::id).toList().containsAll(input.items()))
                        error = VERSION_CHANGED;
                    else {
                        var choice = new Insurance.Claim(UUID.randomUUID(), letter.batch(),
                                input.items().stream().map(ItemId::new).toList());
                        estimate = await(store.insurance().preview(session, choice));
                        offer = new Offer(UUID.randomUUID(), estimate.stored(), estimate.overflow());
                    }
                }
                case CONFIRM, CANCEL -> {
                    if (old == null || page.offer() == null || !page.offer().token().equals(input.reference())) {
                        error = CONFIRM_REQUIRED;
                    } else if (input.op() == Op.CONFIRM) {
                        var receipt = await(store.insurance().confirm(session, old));
                        if (!receipt.done()) {
                            tray = new TransferDesk(store, session, true);
                            return tray.current();
                        }
                        stored = receipt.moved();
                    }
                }
                case CLOSE -> { }
            }
        } catch (CompletionException failure) {
            if (!(failure.getCause() instanceof Admission.Rejected rejected) || rejected.reason() == STALE_CONNECTION)
                throw failure;
            error = rejected.reason();
        }
        page = read(input.serial(), index, offer, stored, error, input.op() == Op.CLOSE);
        return page;
    }

    private Page read(int serial, int index, Offer offer, int stored, Admission.Reason error, boolean closed) {
        var box = await(store.insurance().mailbox(session));
        var letters = box.letters();
        if (offer != null) {
            index = -1;
            for (int i = 0; i < letters.size(); i++)
                if (letters.get(i).batch().equals(estimate.claim().batch())) index = i;
            // A sweep or expiration can occur between the read-only quote and this response.
            if (index < 0 || !letters.get(index).ready().stream().map(i -> i.id()).toList()
                    .containsAll(estimate.claim().items())) {
                error = index >= 0 && box.now() >= letters.get(index).expires() ? EXPIRED : VERSION_CHANGED;
                estimate = null;
                offer = null;
            }
        }
        index = Math.clamp(index, 0, Math.max(0, letters.size() - 1));
        Letter letter = null;
        if (!letters.isEmpty()) {
            var d = letters.get(index);
            var items = d.ready().stream().map(i -> new Piece(i.id().value(), i.template(), i.quantity(),
                    i.chargePercent().orElse(-1), i.remaining(), i.durability())).toList();
            letter = new Letter(d.batch(), d.trader(), d.delivered(), d.expires(), d.claimed(), d.expired(), items);
        }
        return new Page(serial == 0 ? UUID.randomUUID() : page.ticket(), serial, box.now(), index,
                letters.size(), letter, offer, stored, error, closed);
    }
}
