package com.github.gerolndnr.connectionguard.core.player;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;

/** Contract with the TypeScript classifier: the cases come from the cloud protocol package (punishment-reason-cases.json). */
class PunishmentReasonsTest {
    @Test void everySharedCaseGetsTheSameCategoryAsInTypeScript() throws Exception {
        JsonArray cases;
        try (InputStream in = getClass().getResourceAsStream("/cloud-protocol/punishment-reason-cases.json")) {
            cases = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonArray();
        }
        assertTrue(cases.size() >= 80);
        for (JsonElement e : cases) {
            JsonObject c = e.getAsJsonObject();
            String reason = c.get("reason").isJsonNull() ? null : c.get("reason").getAsString();
            assertEquals(c.get("category").getAsString(), PunishmentReasons.classify(reason), "reason: " + reason);
        }
    }

    @Test void theShippedRulesAreTheProtocolVersion() {
        assertEquals(1, PunishmentReasons.version());
    }

    @Test void readingMatchesNormalizeReason() {
        assertEquals(Arrays.asList("cheating", "30d"), PunishmentReasons.normalize("&4Cheating &7(30d)"));
        assertEquals(Arrays.asList("x", "ray"), PunishmentReasons.normalize("§lX-Ray"));
        assertEquals(Collections.singletonList("hex"), PunishmentReasons.normalize("&#12ab34hex"));
        assertEquals(Arrays.asList("evasion", "de", "baneo"), PunishmentReasons.normalize("Evasión de baneo"));
        assertEquals(Collections.singletonList("strasse"), PunishmentReasons.normalize("STRAßE"));
        assertEquals(Arrays.asList("rassistische", "ausserungen"), PunishmentReasons.normalize("Rassistische Äußerungen"));
        assertEquals(Collections.singletonList("irkcilik"), PunishmentReasons.normalize("Irkçılık"));
        assertEquals(Collections.singletonList("обход"), PunishmentReasons.normalize("ОБХОД"));
        assertTrue(PunishmentReasons.normalize("  -- ").isEmpty());
        StringBuilder longReason = new StringBuilder();
        for (int i = 0; i < 600; i++) longReason.append('a');
        assertEquals(512, PunishmentReasons.normalize(longReason.append(" hacking").toString()).get(0).length(), "only the first 512 units are read");
    }

    @Test void termsMatchConsecutiveTokensWithWildcards() {
        PunishmentReasons rules = PunishmentReasons.read(new StringReader("{\"version\":9,\"unknown\":[\"banned\"],\"rules\":["
                + "{\"category\":\"evasion\",\"terms\":[\"ban evasion\",\"*umgehung\"]},"
                + "{\"category\":\"cheating\",\"terms\":[\"hack*\",\"*aura*\"]}]}"));
        assertEquals("evasion", rules.category("Ban evasion (hacking)"), "the first rule wins");
        assertEquals("cheating", rules.category("evasion ban hacking"), "words of a term must follow each other");
        assertEquals("evasion", rules.category("Bannumgehung"));
        assertEquals("cheating", rules.category("killaura"));
        assertEquals("other", rules.category("aur"));
        assertEquals("unknown", rules.category("Banned!"));
        assertEquals("unknown", rules.category(null));
        assertThrows(IllegalArgumentException.class, () -> PunishmentReasons.read(new StringReader(
                "{\"version\":1,\"unknown\":[],\"rules\":[{\"category\":\"spam\",\"terms\":[\"x\"]}]}")));
    }
}
