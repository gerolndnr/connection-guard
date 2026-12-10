package lab.rtt;

import com.google.inject.Inject;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.PostLoginEvent;
import com.velocitypowered.proxy.connection.MinecraftConnection;
import com.velocitypowered.proxy.connection.client.ConnectedPlayer;
import com.velocitypowered.proxy.network.Connections;
import com.velocitypowered.proxy.protocol.StateRegistry;
import com.velocitypowered.proxy.protocol.packet.KeepAlivePacket;
import io.netty.channel.Channel;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import io.netty.channel.epoll.EpollSocketChannel;
import io.netty.channel.epoll.EpollTcpInfo;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;

/** Only compiled into the lab observer JAR, never the Connection Guard plugin. */
public final class RttWire {
    private final Logger log;

    @Inject
    public RttWire(Logger log) {
        this.log = log;
    }

    @Subscribe
    public void joined(PostLoginEvent event) {
        String name = event.getPlayer().getUsername();
        if (!name.matches("rtb[a-z]{2}[0-9]{4}")) return;
        MinecraftConnection connection = ((ConnectedPlayer) event.getPlayer()).getConnection();
        Channel channel = connection.getChannel();
        if (!(channel instanceof EpollSocketChannel)) {
            log.warn("RTT_NO_TCP {}", name);
            return;
        }
        EpollSocketChannel socket = (EpollSocketChannel) channel;
        channel.eventLoop().execute(() -> {
            if (channel.isActive()) {
                channel.pipeline().addBefore(Connections.HANDLER, "cg-rtt-lab", new ChannelDuplexHandler() {
                    private final Map<Long, Long> sends = new LinkedHashMap<>();

                    @Override
                    public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) throws Exception {
                        if (msg instanceof KeepAlivePacket && connection.getState() == StateRegistry.PLAY) {
                            if (sends.size() == 32) sends.remove(sends.keySet().iterator().next());
                            sends.put(((KeepAlivePacket) msg).getRandomId(), System.nanoTime());
                        }
                        super.write(ctx, msg, promise);
                    }

                    @Override
                    public void channelRead(ChannelHandlerContext ctx, Object msg) throws Exception {
                        if (msg instanceof KeepAlivePacket && connection.getState() == StateRegistry.PLAY) {
                            long received = System.nanoTime();
                            Long sent = sends.remove(((KeepAlivePacket) msg).getRandomId());
                            if (sent != null) {
                                EpollTcpInfo info = socket.tcpInfo();
                                if (info.rtt() > 0) {
                                    log.info("RTT_SAMPLE {} {} {} {} {}", name, (received - sent) / 1000L,
                                            info.rtt(), info.rttvar(), info.totalRetrans());
                                }
                            }
                        }
                        super.channelRead(ctx, msg);
                    }
                });
            }
        });
    }
}
