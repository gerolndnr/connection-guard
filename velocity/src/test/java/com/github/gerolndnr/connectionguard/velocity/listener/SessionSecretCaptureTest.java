package com.github.gerolndnr.connectionguard.velocity.listener;

import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SessionSecretCaptureTest {
    /** Velocity's packet class name; only the simple name and the getter matter. */
    public static final class EncryptionResponsePacket {
        private final byte[] sharedSecret;
        EncryptionResponsePacket(byte[] sharedSecret) { this.sharedSecret = sharedSecret; }
        public byte[] getSharedSecret() { return sharedSecret; }
    }
    public static final class ServerLoginPacket { }

    private static final class Velocity extends ChannelInboundHandlerAdapter {
        final List<Object> received = new ArrayList<>();
        @Override public void channelRead(ChannelHandlerContext ctx, Object msg) { received.add(msg); }
    }

    @Test void copiesTheSecretPassesThePacketOnAndRemovesItself() {
        Velocity velocity = new Velocity();
        EmbeddedChannel channel = new EmbeddedChannel();
        channel.pipeline().addLast(SessionSecretCapture.VELOCITY_HANDLER, velocity);
        List<byte[]> captured = new ArrayList<>();
        assertTrue(SessionSecretCapture.install(channel, captured::add));
        assertFalse(SessionSecretCapture.install(channel, captured::add), "installed once per channel");
        byte[] secret = { 1, 2, 3 };
        EncryptionResponsePacket packet = new EncryptionResponsePacket(secret);
        channel.writeInbound(packet);
        assertSame(packet, velocity.received.get(0), "Velocity gets the same packet");
        assertArrayEquals(secret, captured.get(0));
        assertNotSame(secret, captured.get(0), "a copy, so wiping it leaves Velocity's packet alone");
        assertNull(channel.pipeline().get(SessionSecretCapture.NAME));
    }

    @Test void anOfflineLoginRemovesItAfterAFewPackets() {
        Velocity velocity = new Velocity();
        EmbeddedChannel channel = new EmbeddedChannel();
        channel.pipeline().addLast(SessionSecretCapture.VELOCITY_HANDLER, velocity);
        List<byte[]> captured = new ArrayList<>();
        assertTrue(SessionSecretCapture.install(channel, captured::add));
        for (int i = 0; i < SessionSecretCapture.MAX_PACKETS; i++) channel.writeInbound(new ServerLoginPacket());
        assertEquals(SessionSecretCapture.MAX_PACKETS, velocity.received.size());
        assertNull(channel.pipeline().get(SessionSecretCapture.NAME));
        assertTrue(captured.isEmpty());
    }

    @Test void aFailingSinkNeverStopsTheLogin() {
        Velocity velocity = new Velocity();
        EmbeddedChannel channel = new EmbeddedChannel();
        channel.pipeline().addLast(SessionSecretCapture.VELOCITY_HANDLER, velocity);
        assertTrue(SessionSecretCapture.install(channel, secret -> { throw new IllegalStateException("full"); }));
        channel.writeInbound(new EncryptionResponsePacket(new byte[] { 9 }));
        assertEquals(1, velocity.received.size());
        assertNull(channel.pipeline().get(SessionSecretCapture.NAME));
    }

    @Test void nothingIsInstalledWithoutVelocitysHandlerOrOnOtherObjects() {
        assertFalse(SessionSecretCapture.install(new EmbeddedChannel(), secret -> { }));
        assertFalse(SessionSecretCapture.install(new Object(), secret -> { }));
        assertFalse(SessionSecretCapture.install(null, secret -> { }));
        SessionSecretCapture.uninstall(new Object());
    }
}
