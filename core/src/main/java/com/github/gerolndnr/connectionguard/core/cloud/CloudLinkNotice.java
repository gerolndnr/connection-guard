package com.github.gerolndnr.connectionguard.core.cloud;

import com.github.gerolndnr.connectionguard.core.notice.ChatLine;
import com.github.gerolndnr.connectionguard.core.messages.Lines;
import com.github.gerolndnr.connectionguard.core.messages.ChatWidth;
import com.github.gerolndnr.connectionguard.core.ConnectionGuard;
import com.github.gerolndnr.connectionguard.core.messages.MessageCatalog;
import java.util.*;

/** The in-game hint for staff: a presentation-only snapshot. URLs are validated by CloudSync; no network on a join. */
public final class CloudLinkNotice {
    public static final String PERMISSION = "connectionguard.command.cloud";
    private static final String DASHBOARD = "https://app.connectionguard.net";
    public final String url, description, action, hover, help;
    CloudLinkNotice(String rawUrl, String source) { this(ConnectionGuard.getMessages(), rawUrl, source); }
    CloudLinkNotice(MessageCatalog messages, String rawUrl, String source) {
        url = sourced(rawUrl == null ? DASHBOARD : rawUrl, source);
        description = messages.getString("cloud.notice-description");
        action = messages.getString("cloud.notice-action");
        hover = messages.getString("cloud.notice-hover");
        help = messages.getString(rawUrl == null ? "cloud.notice-registering" : "cloud.notice-link-help");
    }
    /**
     * The hint in the chat: the shield and the description, then the button that opens the link, then the help in grey.
     * Button and help share a line when it fits the chat.
     */
    public List<ChatLine> lines() {
        int room = ChatWidth.CHAT - ChatWidth.width(ChatLine.MARK);
        ChatLine first = ChatLine.builder().mark().text(Lines.TEXT + ChatWidth.fit(description, room), description).build();
        ChatLine.Builder both = ChatLine.builder().indent().open(action, hover, url).text("  " + Lines.MUTED + help);
        if (both.width() <= ChatWidth.CHAT) return Arrays.asList(first, both.build());
        return Arrays.asList(first,
                ChatLine.builder().indent().open(action, hover, url).build(),
                ChatLine.builder().indent().text(Lines.MUTED + ChatWidth.fit(help, room), help).build());
    }
    /** Current API link has no query/fragment; support either safely for future presentation URLs. */
    static String sourced(String url, String source) {
        if (!Arrays.asList("console", "join", "command").contains(source)) throw new IllegalArgumentException("Invalid link source.");
        int fragment = url.indexOf('#');
        String head = fragment < 0 ? url : url.substring(0, fragment);
        return head + (head.contains("?") ? "&" : "?") + "src=" + source + (fragment < 0 ? "" : url.substring(fragment));
    }
}
