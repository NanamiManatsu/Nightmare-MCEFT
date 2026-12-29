package io.github.nanamimanatsu.fieldprobe;

import io.github.nanamimanatsu.mceft.storage.Admission;
import io.github.nanamimanatsu.mceft.storage.AdmissionStore;
import io.github.nanamimanatsu.mceft.storage.Scav;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletionException;

import static io.github.nanamimanatsu.fieldprobe.FieldProbe.await;
import static io.github.nanamimanatsu.fieldprobe.TransferWire.*;
import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.*;

/** Serialised on the isolated trial host. Mutations and their idempotent receipts belong to ScavStore. */
final class TransferDesk {
    private final AdmissionStore store;
    private final AdmissionStore.Session session;
    private final UUID actor;
    private final boolean fromMail;
    private final UUID ticket = UUID.randomUUID();
    private Request previous;
    private Page current;
    private long revision;

    TransferDesk(AdmissionStore store, AdmissionStore.Session session) {
        this(store, session, false);
    }

    TransferDesk(AdmissionStore store, AdmissionStore.Session session, boolean fromMail) {
        this.store = store;
        this.session = session;
        this.fromMail = fromMail;
        actor = await(store.scavs().pending(session)).orElseThrow().actor();
        current = refresh(0, null, null, false);
    }

    Page current() { return current; }

    Page accept(Request input) {
        if (!ticket.equals(input.ticket()) || current.closing()) return null;
        if (input.equals(previous)) return current;
        if (input.serial() != current.serial() + 1) return null;
        var service = store.scavs();
        Scav.Confirmation quote = null;
        Admission.Reason error = null;
        boolean closing = false;
        try {
            if (fromMail && (input.op() == Op.COLLECT || input.op() == Op.CHANGE && !input.action().sorting())) {
                error = FORBIDDEN;
            } else if (input.op() == Op.CHANGE) {
                var command = input.command(actor);
                if (input.action().irreversible() && input.confirmation() == null) {
                    quote = await(service.preview(session, command));
                } else {
                    var receipt = await(service.apply(session, command, input.confirmation()));
                    revision = Math.max(revision, receipt.revision());
                }
            } else if (input.revision() != revision) {
                error = VERSION_CHANGED;
            } else {
                switch (input.op()) {
                    case CANCEL -> await(service.cancel(session, input.confirmation()));
                    case COLLECT -> await(service.claim(session, actor));
                    case FINISH -> {
                        if (!current.done()) error = current.sorting() ? SORT_REQUIRED : TRANSFER_REQUIRED;
                        else closing = true;
                    }
                    default -> throw new AssertionError();
                }
            }
        } catch (CompletionException failure) {
            if (!(failure.getCause() instanceof Admission.Rejected rejected) || rejected.reason() == STALE_CONNECTION)
                throw failure;
            error = rejected.reason();
        }
        if (current.quote() != null) await(service.cancel(session, current.quote().token()));
        previous = input;
        current = refresh(input.serial(), quote, error, closing);
        return current;
    }

    private Page refresh(int serial, Scav.Confirmation quote, Admission.Reason error, boolean closing) {
        var pending = await(store.scavs().pending(session));
        if (pending.isPresent()) {
            var panel = pending.get();
            if (!actor.equals(panel.actor()) || panel.fromMail() != fromMail
                    || fromMail && !panel.remaining().entries().isEmpty())
                throw new IllegalStateException("Changed handoff");
            revision = panel.revision();
            return new Page(ticket, serial, revision, panel.stash().layout().grids().get("main"),
                    CarriedGear.entries(panel.remaining()), CarriedGear.entries(panel.tray()),
                    CarriedGear.entries(panel.stash()), quote, error, 0, false, false);
        }
        var stash = ((Admission.Preparation) await(store.view(session))).stash();
        var payment = fromMail ? java.util.Optional.<Scav.Payment>empty() : await(store.scavs().payment(session, actor));
        return new Page(ticket, serial, revision, stash.layout().grids().get("main"), List.of(), List.of(),
                CarriedGear.entries(stash), null, error, payment.map(Scav.Payment::amount).orElse(0L),
                payment.isPresent() && payment.get().claimedSeconds() != null, closing);
    }
}
