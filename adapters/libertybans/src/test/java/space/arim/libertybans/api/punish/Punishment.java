// SPDX-License-Identifier: AGPL-3.0-or-later
package space.arim.libertybans.api.punish;
import java.time.Instant;
/** Test stand-in with the LibertyBans 1.1.4 API names the feed reads. */
public interface Punishment extends PunishmentBase {
    long getIdentifier();
    Instant getStartDate();
    Instant getEndDate();
    default boolean isPermanent() { return Instant.MAX.equals(getEndDate()); }
    default boolean isExpired() { return !isPermanent() && Instant.now().isAfter(getEndDate()); }
}
