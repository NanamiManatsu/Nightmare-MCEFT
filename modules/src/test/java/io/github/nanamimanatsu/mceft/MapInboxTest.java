package io.github.nanamimanatsu.mceft;

import io.github.nanamimanatsu.mceft.MapChannel.Anchor;
import io.github.nanamimanatsu.mceft.MapChannel.Start;
import io.github.nanamimanatsu.mceft.MapChannel.State;
import io.github.nanamimanatsu.mceft.audio.step.Gait;
import io.github.nanamimanatsu.mceft.audio.step.Surface;
import io.github.nanamimanatsu.mceft.environment.EnvironmentRounds;
import io.github.nanamimanatsu.mceft.environment.MapCourse.Progress;
import io.github.nanamimanatsu.mceft.environment.RaidEnvironment;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static io.github.nanamimanatsu.mceft.environment.MapCourse.Gate.*;
import static io.github.nanamimanatsu.mceft.environment.MapCourse.Phase.*;
import static org.junit.jupiter.api.Assertions.*;

class MapInboxTest {
    private final UUID player = UUID.randomUUID();
    private final UUID session = UUID.randomUUID();
    private final UUID subscription = UUID.randomUUID();
    private final UUID raid = UUID.randomUUID();
    private final Anchor anchor = new Anchor(ResourceLocation.fromNamespaceAndPath("mceft", "test"), -3, 80, 5);
    private final MapInbox inbox = new MapInbox();
    private final RaidEnvironment timeline = RaidEnvironment.fromUnix(raid, 10, false,
            List.of(new RaidEnvironment.Keyframe(0, .8, 0, .1)));
    private final EnvironmentInbox.Reading sample = new EnvironmentInbox.Reading(subscription, timeline, 1234);

    private State snapshot(long elapsed, Progress progress) {
        return new State(session, subscription, raid, elapsed, progress == null ? null : anchor, progress);
    }

    private StepChannel step(long elapsed, long sequence, boolean own) {
        return new StepChannel(session, subscription, raid, elapsed, sequence, Surface.WOOD, Gait.WALK, own ? 1 : .4f, own);
    }

    private void startSteps() {
        inbox.begin(subscription);
        assertTrue(inbox.accept(session, sample, snapshot(500, new Progress(TRAVELLING, WEST, 0))));
        inbox.bindSteps(player);
    }

    @Test void stepsRequireTheBoundVisitAndMatchingWeatherBeforeConsumingASequence() {
        var packet = step(1200, 1, true);
        var progress = new Progress(TRAVELLING, WEST, 0);
        inbox.begin(subscription);
        assertFalse(inbox.accept(session, sample, packet));
        assertTrue(inbox.accept(session, sample, snapshot(500, progress)));
        assertFalse(inbox.accept(session, sample, packet));
        inbox.bindSteps(player);
        assertTrue(inbox.ownsSteps(player));
        assertFalse(inbox.ownsSteps(UUID.randomUUID()));
        assertFalse(inbox.accept(session, null, packet));
        var otherSession = UUID.randomUUID();
        assertFalse(inbox.accept(otherSession, sample, packet));
        assertFalse(inbox.accept(otherSession, sample,
                new StepChannel(otherSession, subscription, raid, 1200, 2, Surface.WOOD, Gait.RUN, 1, true)));
        assertFalse(inbox.accept(otherSession, sample, new State(otherSession, subscription, raid, 600, anchor, progress)));
        assertFalse(inbox.accept(session, new EnvironmentInbox.Reading(UUID.randomUUID(), timeline, 1234), packet));
        var otherRaid = UUID.randomUUID();
        var otherClock = new EnvironmentInbox.Reading(subscription, RaidEnvironment.fromUnix(otherRaid, 10, false,
                List.of(new RaidEnvironment.Keyframe(0, .8, 0, .1))), 1234);
        assertFalse(inbox.accept(session, otherClock, packet));
        assertFalse(inbox.accept(session, otherClock,
                new StepChannel(session, subscription, otherRaid, 1200, 2, Surface.WOOD, Gait.RUN, 1, true)));
        assertFalse(inbox.accept(session, otherClock, new State(session, subscription, otherRaid, 600, anchor, progress)));
        assertTrue(inbox.accept(session, sample, packet));
        assertEquals(packet, inbox.pollStep(1234));
        assertNull(inbox.pollStep(1234));
    }

    @Test void sameTickContactsStayOrderedAndOnlyOwnContactsChangeTheStatus() {
        startSteps();
        var own = step(1200, 2, true);
        var other = step(1200, 3, false);
        assertTrue(inbox.accept(session, sample, own));
        assertTrue(inbox.accept(session, sample, other));
        assertFalse(inbox.accept(session, sample, other));
        assertFalse(inbox.accept(session, sample, step(1210, 1, true)));
        assertEquals(own, inbox.pollStep(1234));
        assertEquals(other, inbox.pollStep(1234));
        assertNull(inbox.pollStep(1234));
        assertEquals(own, inbox.latestSelf());
    }

    @Test void ageLimitAppliesAtBothReceiptAndPlaybackAndFutureClockSkewIsBounded() {
        startSteps();
        long now = sample.elapsedMs();
        assertFalse(inbox.accept(session, sample, step(now + 1501, 99, true)));
        assertFalse(inbox.accept(session, sample, step(now - 351, 1, true)));
        assertNull(inbox.latestSelf());
        assertTrue(inbox.accept(session, sample, step(now - 350, 2, false)));
        var fresh = step(now, 3, false);
        assertTrue(inbox.accept(session, sample, fresh));
        assertEquals(fresh, inbox.pollStep(now + 350));
        assertNull(inbox.pollStep(now + 350));
        assertTrue(inbox.accept(session, sample, step(now + 1500, 4, false)));
    }

    @Test void queueKeepsTheLatestThirtyTwoAndNewMapStartsWithFreshOwnershipAndSequence() {
        startSteps();
        for (int i = 1; i <= 35; i++) assertTrue(inbox.accept(session, sample, step(1200, i, i == 35)));
        for (int i = 4; i < 35; i++) assertEquals(step(1200, i, false), inbox.pollStep(1234));
        assertEquals(step(1200, 35, true), inbox.latestSelf());
        var next = UUID.randomUUID();
        var nextClock = new EnvironmentInbox.Reading(next, timeline, 1234);
        inbox.begin(next);
        assertNull(inbox.pollStep(1234));
        assertNull(inbox.latestSelf());
        var nextAnchor = new Anchor(anchor.dimension(), 90, 70, -10);
        assertTrue(inbox.accept(session, nextClock,
                new State(session, next, raid, 1234, nextAnchor, new Progress(TRAVELLING, EAST, 0))));
        assertFalse(inbox.ownsSteps(player));
        inbox.bindSteps(player);
        assertFalse(inbox.accept(session, nextClock, step(1200, 36, false)));
        var nextStep = new StepChannel(session, next, raid, 1234, 1, Surface.METAL, Gait.RUN, 1, true);
        assertTrue(inbox.accept(session, nextClock, nextStep));
        assertEquals(nextStep, inbox.pollStep(1234));
    }

    @Test void terminalUpdatesClearBufferedContactsBeforeTheNextClientTick() {
        for (State end : List.of(snapshot(1300, null), snapshot(1300, new Progress(EXTRACTED, WEST, 0)),
                snapshot(EnvironmentRounds.DURATION_MS, new Progress(EXPIRED, WEST, 0)))) {
            startSteps();
            assertTrue(inbox.accept(session, sample, step(1200, 1, true)));
            assertTrue(inbox.accept(session, sample, end));
            inbox.bindSteps(player);
            assertFalse(inbox.ownsSteps(player));
            assertNull(inbox.latestSelf());
            assertNull(inbox.pollStep(1300));
            assertFalse(inbox.accept(session, sample, step(1234, 2, false)));
        }
    }

    @Test void onlySessionAndSubscriptionGoUpstream() {
        var bytes = new FriendlyByteBuf(Unpooled.buffer());
        try {
            var start = new Start(session, subscription);
            Start.CODEC.encode(bytes, start);
            assertEquals(32, bytes.readableBytes());
            assertEquals(start, Start.CODEC.decode(bytes));
            for (var next : List.of(snapshot(0, new Progress(SEEK_SPAWN, null, 0)),
                    snapshot(50, new Progress(TRAVELLING, WEST, 0)),
                    snapshot(100, new Progress(COUNTDOWN, EAST, 7980)),
                    snapshot(8080, new Progress(EXTRACTED, EAST, 0)),
                    snapshot(EnvironmentRounds.DURATION_MS, new Progress(EXPIRED, null, 0)),
                    snapshot(0, null))) {
                State.CODEC.encode(bytes, next);
                assertEquals(next, State.CODEC.decode(bytes));
                assertEquals(0, bytes.readableBytes());
            }
        } finally {
            bytes.release();
        }
    }

    @Test void rejectOtherPlayersRoundsAndReplacedSubscriptions() {
        var first = snapshot(500, new Progress(TRAVELLING, WEST, 0));
        assertFalse(inbox.accept(session, sample, first));
        inbox.begin(subscription);
        assertFalse(inbox.accept(session, null, first));
        assertFalse(inbox.accept(UUID.randomUUID(), sample, first));
        assertFalse(inbox.accept(session, sample,
                new State(session, subscription, UUID.randomUUID(), 1, anchor, first.progress())));
        assertFalse(inbox.accept(session, new EnvironmentInbox.Reading(UUID.randomUUID(), timeline, 1234), first));
        assertTrue(inbox.accept(session, sample, first));
        assertFalse(inbox.accept(session, sample, first));
        var otherAnchor = new Anchor(anchor.dimension(), 100, 0, 0);
        assertFalse(inbox.accept(session, sample,
                new State(session, subscription, raid, 501, otherAnchor, first.progress())));
        inbox.begin(UUID.randomUUID());
        assertNull(inbox.state());
        assertFalse(inbox.accept(session, sample, first));
    }

    @Test void neverReopenAnEndedVisit() {
        inbox.begin(subscription);
        var held = new Progress(COUNTDOWN, WEST, 8000);
        assertTrue(inbox.accept(session, sample, snapshot(1000, held)));
        assertFalse(inbox.accept(session, sample, snapshot(995, null)));
        assertTrue(inbox.accept(session, sample, snapshot(9000, new Progress(EXTRACTED, WEST, 0))));
        assertTrue(inbox.state().ended());
        assertFalse(inbox.accept(session, sample, snapshot(9050, held)));
        inbox.clear();
        assertNull(inbox.state());
        assertNull(inbox.subscription());
    }

    @Test void rejectImpossibleDurationsAndMissingGate() {
        inbox.begin(subscription);
        assertFalse(inbox.accept(session, sample, snapshot(0, new Progress(COUNTDOWN, WEST, 8001))));
        assertThrows(IllegalArgumentException.class, () -> snapshot(0, new Progress(COUNTDOWN, WEST, 300001)));
        assertThrows(IllegalArgumentException.class, () -> snapshot(0, new Progress(COUNTDOWN, null, 55)));
        assertThrows(IllegalArgumentException.class, () -> snapshot(0, new Progress(EXTRACTED, EAST, 1)));
        assertThrows(IllegalArgumentException.class, () -> snapshot(-1, null));
        assertThrows(IllegalArgumentException.class, () -> snapshot(EnvironmentRounds.DURATION_MS + 1, null));
    }

    @Test void routeHudReflectsOnlyServerTimeAndClearsTheBarOnCancel() {
        var walking = snapshot(100, new Progress(TRAVELLING, WEST, 0));
        var hint = MapHud.describe(walking, "庭院", false, -5.5, 80, 5.5);
        assertEquals("13 格", hint.value());
        assertTrue(hint.title().contains("东门"));
        var half = snapshot(5000, new Progress(COUNTDOWN, WEST, 4000));
        var bar = MapHud.describe(half, "庭院", false, 7.5, 80, 5.5);
        assertEquals(.5f, bar.filled());
        assertEquals("4.0 秒", bar.value());
        var last = snapshot(8999, new Progress(COUNTDOWN, WEST, 1));
        assertEquals("0.1 秒", MapHud.describe(last, "庭院", false, 7.5, 80, 5.5).value());
        var cancelled = MapHud.describe(walking, "木屋", true, 1, 80, 5);
        assertTrue(cancelled.title().contains("取消"));
        assertEquals(0f, cancelled.filled());
    }
}
