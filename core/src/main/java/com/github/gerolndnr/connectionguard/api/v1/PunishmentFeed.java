package com.github.gerolndnr.connectionguard.api.v1;

/**
 * Punishments a moderation plugin issued on this server, contributed to Player Intelligence when this server is linked
 * and its network contributes. Connection Guard never denies, kicks or punishes because of them, and the reason text
 * stays on this server: it is sorted into a category here and only the category is sent. Calls return at once and are
 * safe from any thread; nothing is collected while contributions are off.
 */
public interface PunishmentFeed extends AutoCloseable {
    /** A punishment was issued. A second report with the same ref is ignored. */
    void issued(PunishmentRecord record);
    /** A punishment was lifted before it ran out (unban, unmute, pardon); ref as given to {@link #issued}. */
    void revoked(String ref, long revokedAtMillis);
    /** Stops this feed; later calls are ignored. */
    @Override void close();
}
