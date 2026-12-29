package io.github.nanamimanatsu.mceft.storage;

import java.util.concurrent.BlockingQueue;

/** Opt-in measurements for one development ledger. No SQL, account or payload data is retained. */
public final class AdmissionMetrics {
    public record Window(int waiting, long oldestNanos, int started, long maxWaitNanos,
                         int commits, long commitNanos, long maxCommitNanos) {}

    private final BlockingQueue<Runnable> queue;
    private int started, commits;
    private long maxWait, totalCommit, maxCommit;

    AdmissionMetrics(BlockingQueue<Runnable> queue) { this.queue = queue; }

    private record Timed(long queued, AdmissionMetrics owner, Runnable work) implements Runnable {
        @Override public void run() {
            owner.start(System.nanoTime() - queued);
            work.run();
        }
    }

    Runnable wrap(Runnable request) { return new Timed(System.nanoTime(), this, request); }

    private synchronized void start(long nanos) {
        started++;
        maxWait = Math.max(maxWait, nanos);
    }

    synchronized void committed(long nanos) {
        commits++;
        totalCommit += nanos;
        maxCommit = Math.max(maxCommit, nanos);
    }

    /** Queue depth and oldest age are sampled. The other counters cover all events since the last drain. */
    public synchronized Window drain() {
        var head = queue.peek();
        long age = head instanceof Timed timed ? System.nanoTime() - timed.queued : 0;
        var result = new Window(queue.size(), age, started, maxWait, commits, totalCommit, maxCommit);
        started = commits = 0;
        totalCommit = maxWait = maxCommit = 0;
        return result;
    }
}
