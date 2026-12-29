package io.github.nanamimanatsu.fieldprobe;

import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.LongSupplier;

import static io.github.nanamimanatsu.fieldprobe.FieldProbe.check;
import static java.nio.file.StandardOpenOption.CREATE_NEW;

/** Local controls probe only. Count framed application bytes at the server; never inspect or retain data.
 * Changes of phase run on the server. The channel event loop owns reads and writes. */
final class LoopbackVolume extends ChannelDuplexHandler {
    private static final long SECOND = 1_000_000_000L;
    private static final String HEADER = "phase\tbeginNs\tendNs\tinBytes\toutBytes\n";
    private final StringBuilder phases = new StringBuilder(HEADER), windows = new StringBuilder(HEADER);
    private final LongSupplier clock;
    private Channel channel;
    private int compression;
    private boolean active, invalid;
    private String phase = "LOBBY";
    private long origin, begin, bucket, in, out, startIn, startOut, bucketIn, bucketOut;

    LoopbackVolume() { this(System::nanoTime); }
    LoopbackVolume(LongSupplier clock) { this.clock = clock; }

    void attach(Channel link, int threshold) {
        if (channel != null) {
            check(channel == link && threshold == compression, "C38 changed connection");
            return;
        }
        check(link.isActive() && link.remoteAddress() instanceof InetSocketAddress remote
                && remote.getAddress() != null && remote.getAddress().isLoopbackAddress()
                && link.localAddress() instanceof InetSocketAddress local
                && local.getAddress() != null && local.getAddress().isLoopbackAddress()
                && threshold >= 0 && link.pipeline().get("compress") != null
                && link.pipeline().get("decompress") != null, "C38 expected one compressed loopback connection");
        channel = link;
        compression = threshold;
        link.pipeline().addFirst("mceft_volume", this);
    }

    @Override public synchronized void handlerAdded(ChannelHandlerContext ctx) {
        origin = clock.getAsLong();
        active = true;
    }

    @Override public synchronized void handlerRemoved(ChannelHandlerContext ctx) {
        if (active) invalid = true;
        active = false;
    }

    @Override public void channelRead(ChannelHandlerContext ctx, Object msg) {
        count(msg, true);
        ctx.fireChannelRead(msg);
    }

    @Override public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) {
        count(msg, false);
        ctx.write(msg, promise);
    }

    private synchronized void count(Object message, boolean inbound) {
        if (!active) return;
        if (!(message instanceof ByteBuf buffer)) {
            invalid = true;
            return;
        }
        roll(clock.getAsLong() - origin);
        if (inbound) in += buffer.readableBytes();
        else out += buffer.readableBytes();
    }

    private void row(StringBuilder target, String name, long from, long until, long a, long b) {
        target.append(name).append('\t').append(from).append('\t').append(until)
                .append('\t').append(in - a).append('\t').append(out - b).append('\n');
    }

    private void roll(long elapsed) {
        while (elapsed - bucket >= SECOND) {
            row(windows, "SECOND", bucket, bucket + SECOND, bucketIn, bucketOut);
            bucket += SECOND;
            bucketIn = in;
            bucketOut = out;
        }
    }

    synchronized void mark(String next) {
        check(active && !invalid, "C38 missing byte counter");
        if (phase.equals(next)) return;
        long elapsed = clock.getAsLong() - origin;
        check(elapsed > begin, "C38 empty phase");
        roll(elapsed);
        row(phases, phase, begin, elapsed, startIn, startOut);
        startIn = in;
        startOut = out;
        begin = elapsed;
        phase = next;
        if ("DONE".equals(next)) {
            active = false;
            if (elapsed > bucket) row(windows, "TAIL", bucket, elapsed, bucketIn, bucketOut);
        }
    }

    synchronized String evidence() {
        check(!invalid && !active && phase.equals("DONE") && in > 0 && out > 0, "C38 unfinished connection");
        return phases.toString() + windows.substring(HEADER.length());
    }

    void finish(Path directory) {
        check(channel.isActive() && channel.pipeline().first() == this, "C38 channel changed");
        mark("DONE");
        channel.pipeline().remove(this);
        try {
            Files.writeString(directory.resolve("traffic.tsv"), evidence(), CREATE_NEW);
            Files.writeString(directory.resolve("compression.txt"), compression + "\n", CREATE_NEW);
        } catch (IOException ex) {
            throw new IllegalStateException("C38 cannot save counters", ex);
        }
    }
}
