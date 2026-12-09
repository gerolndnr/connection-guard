package com.github.gerolndnr.connectionguard.bungee;

import com.github.gerolndnr.connectionguard.core.messages.LanguageFiles;
import com.github.gerolndnr.connectionguard.core.messages.MessageCatalog;
import net.md_5.bungee.config.Configuration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

import static org.junit.jupiter.api.Assertions.*;

/** Message files left by 0.6.2 (src/test/resources/messages-0.6.2, copied from the 0.6.2 tag) on BungeeCord. */
class BungeeLanguageParserTest {
    private final BungeeLanguageParser parser = new BungeeLanguageParser();

    private static Path old(Path folder, String language) throws Exception {
        Path file = folder.resolve("translation/" + language + ".yml");
        Files.createDirectories(file.getParent());
        try (InputStream source = BungeeLanguageParserTest.class.getResourceAsStream("/messages-0.6.2/" + language + ".yml")) {
            Files.copy(source, file, StandardCopyOption.REPLACE_EXISTING);
        }
        return file;
    }

    @Test void aListWhereNowASectionIsMeansNoValue(@TempDir Path folder) throws Exception {
        Configuration document = parser.parse(old(folder, "en"));
        // 0.6.2: messages.help is a list; BungeeCord's own get("messages.help.0") throws ClassCastException here.
        assertNull(parser.value(document, "messages.help.0"));
        assertNull(parser.value(document, "messages.info.text.0"));
        assertNull(parser.value(document, "messages.vpn-block.more"));
        assertNull(parser.value(document, "nothing.here"));
        assertTrue(parser.value(document, "messages.help") instanceof java.util.List);
        assertEquals("&7It looks like you are using a &bVPN&7. Please &bdisable&7 it!", parser.value(document, "messages.vpn-block"));
    }

    @Test void upgradesTheFilesOf062(@TempDir Path folder) throws Exception {
        for (String language : new String[]{"en", "de", "es"}) {
            Path file = old(folder, language);
            String before = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
            LanguageFiles.Loaded<Configuration> loaded = LanguageFiles.load(folder, language, parser);
            assertEquals(MessageCatalog.defaults(language).getString("messages.access-denied"), loaded.messages.getString("messages.access-denied"), language);
            assertEquals(MessageCatalog.defaults(language).getString("help.doctor"), loaded.messages.getString("help.doctor"), language);
            assertNotEquals(before, new String(Files.readAllBytes(file), StandardCharsets.UTF_8), language + ": the outdated file is replaced");
            assertNotNull(parser.value(parser.parse(file), "messages.access-denied"), language);
        }
    }

    @Test void keepsTheOperatorsOwnTextAndABackup(@TempDir Path folder) throws Exception {
        Path file = old(folder, "en");
        String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8)
                .replace("  vpn-block: '&7It looks like you are using a &bVPN&7. Please &bdisable&7 it!'", "  vpn-block: '&cOwn text of this server'");
        Files.write(file, text.getBytes(StandardCharsets.UTF_8));
        LanguageFiles.Loaded<Configuration> loaded = LanguageFiles.load(folder, "en", parser);
        assertEquals("&cOwn text of this server", loaded.messages.getString("messages.vpn-block"));
        assertTrue(Files.isRegularFile(folder.resolve("translation/en.yml.bak")));
        // And the next start reads the upgraded file as it is.
        assertEquals("&cOwn text of this server", LanguageFiles.load(folder, "en", parser).messages.getString("messages.vpn-block"));
    }
}
