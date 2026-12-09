package com.github.gerolndnr.connectionguard.bungee;

import com.github.gerolndnr.connectionguard.core.messages.LanguageFiles;
import net.md_5.bungee.config.Configuration;
import net.md_5.bungee.config.ConfigurationProvider;
import net.md_5.bungee.config.YamlConfiguration;

import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Message files read with BungeeCord's own YAML. Its {@code Configuration.get("a.b.c")} casts every parent to a section
 * and throws when one is a list or a text. Files of 0.6 and earlier have {@code messages.help} as a list, where 0.7 reads
 * {@code messages.help.0}; the upgrade asks for every current and earlier key, so a plain {@code get} stopped the plugin
 * from starting. Like Bukkit, a parent that is not a section means "no value".
 */
final class BungeeLanguageParser implements LanguageFiles.Parser<Configuration> {
    @Override
    public Configuration parse(Path file) throws Exception {
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            return ConfigurationProvider.getProvider(YamlConfiguration.class).load(reader);
        }
    }

    @Override
    public Object value(Configuration document, String key) {
        Object node = document;
        for (String part : key.split("\\.", -1)) {
            if (!(node instanceof Configuration)) return null;
            node = ((Configuration) node).get(part, null);
        }
        return node;
    }
}
