package io.github.nanamimanatsu.fieldprobe;

import com.mojang.authlib.GameProfile;
import io.netty.channel.Channel;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketListener;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.ProtocolInfo;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.neoforged.neoforge.network.connection.ConnectionType;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

import java.util.ArrayList;
import java.util.List;

/** Runs the server's real placement and removal paths. Outbound packets stop before network serialization. */
final class ProbePlayer extends Connection implements AutoCloseable {
    // Register the listener so vanilla tick flushing and disconnect also use this channel.
    private final EmbeddedChannel transport = new EmbeddedChannel(this);
    private final List<Packet<?>> sent = new ArrayList<>();
    private PacketListener listener;
    final ServerPlayer player;

    ProbePlayer(MinecraftServer server, GameProfile profile) {
        super(PacketFlow.SERVERBOUND);
        var cookie = CommonListenerCookie.createInitial(profile, false);
        if (HostExtension.ENABLED) {
            // This embedded channel has no configuration phase. Use NeoForge's GameTest channel setup.
            NetworkRegistry.configureMockConnection(this);
            cookie = new CommonListenerCookie(profile, 0, cookie.clientInformation(), false, ConnectionType.NEOFORGE);
        }
        player = new ServerPlayer(server, server.overworld(), profile, cookie.clientInformation());
        server.getPlayerList().placeNewPlayer(this, player, cookie);
    }

    @Override public Channel channel() { return transport; }
    @Override public boolean isMemoryConnection() { return true; }
    @Override public boolean isConnected() { return transport.isOpen(); }
    @Override public PacketListener getPacketListener() { return listener; }

    @Override public <T extends PacketListener> void setupInboundProtocol(ProtocolInfo<T> protocol, T handler) {
        listener = handler;
    }

    @Override public void send(Packet<?> packet, PacketSendListener callback, boolean flush) {
        sent.add(packet);
        if (callback != null) callback.onSuccess();
    }

    void clearPackets() { sent.clear(); }

    boolean saw(Class<?> type) { return sent.stream().anyMatch(type::isInstance); }

    boolean listed(GameProfile other) {
        return sent.stream().filter(ClientboundPlayerInfoUpdatePacket.class::isInstance)
                .map(ClientboundPlayerInfoUpdatePacket.class::cast)
                .flatMap(packet -> packet.entries().stream()).anyMatch(e -> e.profileId().equals(other.getId()));
    }

    <T> T last(Class<T> type) {
        return sent.reversed().stream().filter(type::isInstance).map(type::cast).findFirst().orElseThrow();
    }

    <T> T first(Class<T> type) {
        return sent.stream().filter(type::isInstance).map(type::cast).findFirst().orElseThrow();
    }

    @Override public void close() {
        var list = player.server.getPlayerList();
        if (list.getPlayer(player.getUUID()) == player) list.remove(player);
        transport.finishAndReleaseAll();
    }
}
