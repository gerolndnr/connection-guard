// SPDX-License-Identifier: AGPL-3.0-or-later
package com.github.gerolndnr.connectionguard.addons.libertybans;

import com.github.gerolndnr.connectionguard.api.v1.PunishmentFeed;
import com.github.gerolndnr.connectionguard.api.v1.PunishmentRecord;
import org.junit.jupiter.api.Test;
import space.arim.libertybans.api.*;
import space.arim.libertybans.api.event.PostPardonEvent;
import space.arim.libertybans.api.event.PostPunishEvent;
import space.arim.libertybans.api.punish.Punishment;

import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** The feed's reading of LibertyBans events, against stand-ins carrying the 1.1.4 API names; no native plugin runs. */
class LibertyBansFeedTest {
    private static final UUID PLAYER = UUID.fromString("4b1c7d6e-2f3a-4c5b-9d8e-7f6a5b4c3d2e");
    private final List<PunishmentRecord> issued = new ArrayList<>();
    private final List<String> revoked = new ArrayList<>();
    private final PunishmentFeed fake = new PunishmentFeed() {
        @Override public void issued(PunishmentRecord record) { issued.add(record); }
        @Override public void revoked(String ref, long at) { revoked.add(ref); }
        @Override public void close() { }
    };
    private final LibertyBansFeed feed = new LibertyBansFeed(getClass().getClassLoader(), fake, null, null);

    private static Punishment punishment(long id, PunishmentType type, Victim victim, String reason, Instant start, Instant end) {
        return new Punishment() {
            @Override public long getIdentifier() { return id; }
            @Override public Instant getStartDate() { return start; }
            @Override public Instant getEndDate() { return end; }
            @Override public PunishmentType getType() { return type; }
            @Override public Victim getVictim() { return victim; }
            @Override public String getReason() { return reason; }
        };
    }
    private static PostPunishEvent punished(Punishment p) { return () -> p; }
    private static PostPardonEvent pardoned(Punishment p) { return () -> p; }

    @Test void punishmentsOfAccountsAreFedWithTheirReasonForClassification() throws Exception {
        Instant start = Instant.now().minusSeconds(60), end = Instant.now().plusSeconds(3600);
        feed.issued(punished(punishment(41, PunishmentType.BAN, new PlayerVictim(PLAYER), "Cheating", start, Instant.MAX)));
        feed.issued(punished(punishment(42, PunishmentType.MUTE, new CompositeVictim(PLAYER), "Spam", start, end)));
        feed.issued(punished(punishment(43, PunishmentType.BAN, new AddressVictim(), "x", start, Instant.MAX)));
        feed.issued(punished(punishment(44, PunishmentType.BAN, new CompositeVictim(new UUID(0, 0)), "x", start, Instant.MAX)));
        assertEquals(2, issued.size(), "address victims and wildcard composites name no account");
        PunishmentRecord ban = issued.get(0);
        assertEquals("punishments:41", ban.getRef());
        assertEquals(PunishmentRecord.Type.BAN, ban.getType());
        assertEquals(PLAYER, ban.getPlayer());
        assertEquals("Cheating", ban.getReason());
        assertEquals(0, ban.getExpiresAt());
        assertEquals(start.toEpochMilli(), ban.getIssuedAt());
        assertFalse(ban.isIpBan());
        PunishmentRecord mute = issued.get(1);
        assertTrue(mute.isIpBan(), "a composite victim also bans the address");
        assertEquals(end.toEpochMilli(), mute.getExpiresAt());
    }

    @Test void onlyPardonsBeforeTheEndAreRevocations() throws Exception {
        feed.pardoned(pardoned(punishment(41, PunishmentType.BAN, new PlayerVictim(PLAYER), "x", Instant.now().minusSeconds(60), Instant.MAX)));
        feed.pardoned(pardoned(punishment(45, PunishmentType.MUTE, new PlayerVictim(PLAYER), "x", Instant.now().minusSeconds(600), Instant.now().minusSeconds(60))));
        assertEquals(Collections.singletonList("punishments:41"), revoked);
    }

    @Test void withoutTheNativeApiThereIsNoFeed() {
        assertNull(LibertyBansFeed.start(null));
        assertNull(LibertyBansFeed.start(new ClassLoader(null) { }));
    }
}
