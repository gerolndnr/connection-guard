package com.github.gerolndnr.connectionguard.core.cloud;

import com.github.gerolndnr.connectionguard.core.messages.ChatWidth;
import com.github.gerolndnr.connectionguard.core.messages.MessageCatalog;
import com.github.gerolndnr.connectionguard.core.notice.ChatLine;
import org.junit.jupiter.api.Test;
import java.util.Arrays;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class CloudLinkNoticeLinesTest {
    @Test void theDashboardHintFitsTheChatInEveryLanguage() {
        for (String language : Arrays.asList("en", "de", "es"))
            for (String url : Arrays.asList(null, "https://app.connectionguard.net/link/ABCDEFGH")) {
                List<ChatLine> lines = new CloudLinkNotice(MessageCatalog.defaults(language), url, "join").lines();
                for (ChatLine line : lines) {
                    assertTrue(line.width() <= ChatWidth.CHAT, language + ": " + line.width() + " " + line.plain());
                    assertFalse(line.plain().contains(ChatWidth.ELLIPSIS), language + ": " + line.plain());
                }
                assertEquals("⛨ ", lines.get(0).parts.get(0).text);
                ChatLine.Part button = lines.stream().flatMap(line -> line.parts.stream()).filter(part -> part.kind == ChatLine.Kind.BUTTON).findFirst().get();
                assertTrue(button.url.contains("src=join"), button.url);
                assertNull(button.command);
            }
    }
}
