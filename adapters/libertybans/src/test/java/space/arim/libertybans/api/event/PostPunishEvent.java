// SPDX-License-Identifier: AGPL-3.0-or-later
package space.arim.libertybans.api.event;
import space.arim.libertybans.api.punish.Punishment;
/** Test stand-in with the LibertyBans 1.1.4 API names the feed reads. */
public interface PostPunishEvent { Punishment getPunishment(); }
