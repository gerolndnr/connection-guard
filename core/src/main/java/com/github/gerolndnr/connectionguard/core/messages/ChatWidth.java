package com.github.gerolndnr.connectionguard.core.messages;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * How wide text is in the Minecraft chat, in GUI pixels: the advance widths of the client's default font
 * (translation/chat-widths.txt, from ci/chat_widths.py). The chat is {@link #CHAT} wide with default settings; a line
 * that is wider wraps. Characters outside the table come from the client's unifont and are estimated generously.
 */
public final class ChatWidth {
    /** Default chat width: chat width setting 1.0, chat scale 1.0. */
    public static final int CHAT = 320;
    public static final String ELLIPSIS = "…";
    private static final byte[] WIDTHS = load();
    private ChatWidth() { }

    /** Width of section-sign text; bold (§l until the next colour or §r) adds one pixel per character, as in the client. */
    public static int width(String legacy) {
        if (legacy == null) return 0;
        int total = 0;
        boolean bold = false;
        for (int i = 0; i < legacy.length(); ) {
            int point = legacy.codePointAt(i);
            i += Character.charCount(point);
            if (point == '§' && i < legacy.length()) {
                char code = Character.toLowerCase(legacy.charAt(i++));
                if (code == 'l') bold = true;
                else if (code == 'r' || code == 'x' || (code >= '0' && code <= '9') || (code >= 'a' && code <= 'f')) bold = false;
                continue;
            }
            total += of(point) + (bold ? 1 : 0);
        }
        return total;
    }

    /** Plain text shortened with "…" so it is at most {@code max} pixels wide; unchanged when it fits. */
    public static String fit(String plain, int max) {
        if (plain == null) return "";
        if (width(plain) <= max) return plain;
        int room = max - width(ELLIPSIS), used = 0, end = 0;
        while (end < plain.length()) {
            int point = plain.codePointAt(end);
            if (used + of(point) > room) break;
            used += of(point);
            end += Character.charCount(point);
        }
        String kept = plain.substring(0, end);
        while (kept.endsWith(" ") || kept.endsWith("·")) kept = kept.substring(0, kept.length() - 1);
        return kept + ELLIPSIS;
    }

    /** Advance width of one character; unknown ones as the unifont draws them, 9 for wide scripts, 6 otherwise. */
    static int of(int point) {
        if (point < WIDTHS.length && WIDTHS[point] != 0) return WIDTHS[point];
        if (point == 0x200c) return 0;
        return point >= 0x1100 ? 9 : 6;
    }

    private static byte[] load() {
        byte[] widths = new byte[0x10000];
        try (InputStream in = ChatWidth.class.getResourceAsStream("/translation/chat-widths.txt")) {
            if (in == null) throw new IllegalStateException("translation/chat-widths.txt is missing");
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            for (String line; (line = reader.readLine()) != null; ) {
                if (line.isEmpty() || line.startsWith("#")) continue;
                String[] fields = line.split(" ");
                byte width = Byte.parseByte(fields[0]);
                for (int k = 1; k < fields.length; k++) {
                    int dash = fields[k].indexOf('-');
                    int from = Integer.parseInt(dash < 0 ? fields[k] : fields[k].substring(0, dash), 16);
                    int to = dash < 0 ? from : Integer.parseInt(fields[k].substring(dash + 1), 16);
                    for (int point = from; point <= to && point < widths.length; point++) widths[point] = width;
                }
            }
        } catch (IOException failure) { throw new IllegalStateException("translation/chat-widths.txt is unreadable", failure); }
        return widths;
    }
}
