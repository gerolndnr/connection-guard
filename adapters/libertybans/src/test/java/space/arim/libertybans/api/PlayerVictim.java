// SPDX-License-Identifier: AGPL-3.0-or-later
package space.arim.libertybans.api;
import java.util.UUID;
/** Test stand-in with the LibertyBans 1.1.4 API names the feed reads. */
public final class PlayerVictim extends Victim {
    private final UUID uuid;
    public PlayerVictim(UUID uuid) { this.uuid = uuid; }
    @Override public VictimType getType() { return VictimType.PLAYER; }
    public UUID getUUID() { return uuid; }
}
