package com.github.gerolndnr.connectionguard.core.update;

import com.github.gerolndnr.connectionguard.core.messages.ChatWidth;
import com.github.gerolndnr.connectionguard.core.messages.MessageCatalog;
import com.github.gerolndnr.connectionguard.core.notice.ChatLine;
import org.junit.jupiter.api.Test;
import java.util.Arrays;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class UpdateNoticeLinesTest {
    @Test void everyUpdateNoticeFitsTheChatInEveryLanguage() {
        for (String language : Arrays.asList("en", "de", "es"))
            for (String key : Arrays.asList("update.staff-available", "update.staff-urgent", "update.staff-withdrawn"))
                for (String where : Arrays.asList("update.staff-where-proxy", "update.staff-where-server"))
                    for (String[] versions : new String[][]{{"0.10.12", "0.10.11"}, {"0.10.12-rc.3", "0.10.11-rc.2"}})
                        for (boolean install : new boolean[]{true, false}) {
                            MessageCatalog messages = MessageCatalog.defaults(language);
                            Updates.StaffNotice notice = new Updates.StaffNotice(messages, versions[0],
                                    messages.text(key, versions[0], messages.text(where), versions[1]),
                                    messages.text("update.staff-hover", versions[0], versions[1]), key.endsWith("urgent"));
                            List<ChatLine> lines = notice.lines(install);
                            String what = language + " " + key + " " + where + " " + versions[0] + " " + install;
                            for (ChatLine line : lines) assertTrue(line.width() <= ChatWidth.CHAT, what + ": " + line.width() + " " + line.plain());
                            assertFalse(lines.get(0).plain().contains(ChatWidth.ELLIPSIS), what + ": " + lines.get(0).plain());
                            assertEquals("⛨ ", lines.get(0).parts.get(0).text);
                            assertTrue(lines.get(0).parts.get(1).hover.contains("Connection Guard " + versions[0]), what);
                            long buttons = lines.stream().flatMap(line -> line.parts.stream()).filter(part -> part.kind == ChatLine.Kind.BUTTON).count();
                            assertEquals(install ? 2 : 1, buttons, what);
                        }
    }
    @Test void aTooLongOperatorTextIsShortenedAndWholeInTheHover() {
        MessageCatalog messages = MessageCatalog.defaults("en");
        String text = "This server: an update with a very long text that an operator wrote for every member of the staff team";
        ChatLine first = new Updates.StaffNotice(messages, "0.8.0", text, "Connection Guard 0.8.0", false).lines(true).get(0);
        assertTrue(first.width() <= ChatWidth.CHAT && first.plain().endsWith("…"), first.plain());
        assertTrue(first.parts.get(1).hover.startsWith(text));
    }
}
