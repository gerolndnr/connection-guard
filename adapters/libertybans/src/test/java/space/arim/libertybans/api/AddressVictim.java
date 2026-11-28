// SPDX-License-Identifier: AGPL-3.0-or-later
package space.arim.libertybans.api;
/** Test stand-in with the LibertyBans 1.1.4 API names the feed reads. */
public final class AddressVictim extends Victim {
    @Override public VictimType getType() { return VictimType.ADDRESS; }
}
