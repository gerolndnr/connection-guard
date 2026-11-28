package com.github.gerolndnr.connectionguard.core.player.connectors;

import com.github.gerolndnr.connectionguard.core.player.PlayerIntelUploads;
import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.util.Collection;

/**
 * The signed {@code textures} property of a game profile, from whatever the platform keeps: Paper's ProfileProperty
 * set, authlib's PropertyMap (old getters or record accessors), or BungeeCord's Property array. Null when absent.
 */
public final class ProfileTextures {
    private static final int MAX_PROPERTIES = 32;
    private ProfileTextures() { }

    public static Object call(Object target, String method) { return Reflect.call(target, method); }

    public static PlayerIntelUploads.Textures of(Object properties) {
        if (properties == null) return null;
        try {
            Iterable<?> list = null;
            if (properties instanceof Collection<?>) list = (Collection<?>) properties;
            else if (properties.getClass().isArray()) {
                int n = Math.min(MAX_PROPERTIES, Array.getLength(properties));
                Object[] copy = new Object[n];
                for (int i = 0; i < n; i++) copy[i] = Array.get(properties, i);
                list = java.util.Arrays.asList(copy);
            } else {
                // A Guava multimap (authlib PropertyMap): get("textures").
                Method get = properties.getClass().getMethod("get", Object.class);
                Object values = get.invoke(properties, "textures");
                if (values instanceof Collection<?>) list = (Collection<?>) values;
            }
            if (list == null) return null;
            int seen = 0;
            for (Object property : list) {
                if (++seen > MAX_PROPERTIES) break;
                String name = text(property, "getName", "name");
                if (!"textures".equals(name)) continue;
                return PlayerIntelUploads.Textures.of(text(property, "getValue", "value"), text(property, "getSignature", "signature"));
            }
            return null;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) { return null; }
    }

    private static String text(Object target, String getter, String accessor) {
        String value = Reflect.text(target, getter);
        return value != null ? value : Reflect.text(target, accessor);
    }
}
