package com.github.gerolndnr.connectionguard.velocity.listener;

import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.ChannelPipeline;

import java.util.function.Consumer;

/**
 * Copies the client's encrypted shared secret out of its encryption response, so the session check can compute the same
 * server hash Velocity sends to Mojang. It sits right in front of Velocity's own handler for at most {@link #MAX_PACKETS}
 * login packets, passes every packet on unchanged and then removes itself. The copy is still encrypted; it is never
 * logged and is dropped within a minute.
 */
final class SessionSecretCapture extends ChannelInboundHandlerAdapter {
    static final String NAME = "connectionguard-session", VELOCITY_HANDLER = "handler";
    static final int MAX_PACKETS = 4;
    private final Consumer<byte[]> sink;
    private int seen;

    SessionSecretCapture(Consumer<byte[]> sink) { this.sink = sink; }

    /** Adds the capture in front of Velocity's handler; false when the channel is not a Netty channel or has no such handler. */
    static boolean install(Object channel, Consumer<byte[]> sink) {
        if (!(channel instanceof Channel)) return false;
        try {
            ChannelPipeline pipeline = ((Channel) channel).pipeline();
            if (pipeline.get(NAME) != null || pipeline.get(VELOCITY_HANDLER) == null) return false;
            pipeline.addBefore(VELOCITY_HANDLER, NAME, new SessionSecretCapture(sink));
            return true;
        } catch (RuntimeException unavailable) { return false; }
    }

    static void uninstall(Object channel) {
        if (!(channel instanceof Channel)) return;
        try { if (((Channel) channel).pipeline().get(NAME) != null) ((Channel) channel).pipeline().remove(NAME); }
        catch (RuntimeException gone) { /* removed meanwhile */ }
    }

    @Override public void channelRead(ChannelHandlerContext ctx, Object msg) throws Exception {
        boolean done = ++seen >= MAX_PACKETS;
        try {
            byte[] secret = secret(msg);
            if (secret != null) { done = true; sink.accept(secret); }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unreadable) {
            done = true;
        }
        try { ctx.fireChannelRead(msg); }
        finally { if (done) remove(ctx); }
    }

    /** Velocity's EncryptionResponsePacket (EncryptionResponse before 3.3); a copy of its still encrypted secret. */
    static byte[] secret(Object msg) throws ReflectiveOperationException {
        if (msg == null || !msg.getClass().getSimpleName().startsWith("EncryptionResponse")) return null;
        Object value = msg.getClass().getMethod("getSharedSecret").invoke(msg);
        return value instanceof byte[] ? ((byte[]) value).clone() : null;
    }

    private void remove(ChannelHandlerContext ctx) {
        try { if (!ctx.isRemoved()) ctx.pipeline().remove(this); }
        catch (RuntimeException gone) { /* removed meanwhile */ }
    }
}
