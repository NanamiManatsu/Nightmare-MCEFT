package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.storage.Maintenance.*;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class MaintenanceFixture extends InsuranceFixture {
    static final long FORTY = 40 * 60_000L;
    static final UUID NOTICE = id(550);
    long duration = END;
    MaintenanceStore maintenance;

    @Override AdmissionStore trial(boolean fresh) throws Exception {
        var s = fresh ? AdmissionStore.createScheduled(file, catalog, 32) : AdmissionStore.openScheduled(file, catalog, 32);
        maintenance = s.maintenance();
        await(maintenance.configure(duration));
        return s;
    }

    Window announce() {
        var window = await(maintenance.announce(NOTICE));
        run = current(key.dimension());
        assertTrue(run.maintenance());
        return window;
    }

    void reconnect() {
        a = await(store.connect(A));
        b = await(store.connect(B));
    }

    Finish finish(int i) {
        return await(maintenance.finish(i == 1 ? b : a, actor(i))).orElseThrow();
    }

    Confirm warn() { return new Confirm(a, await(maintenance.warn(a, key, actor(0)))); }
}
