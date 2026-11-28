package com.github.gerolndnr.connectionguard.core.player;

import java.util.*;

/** Where reports come from: Intel Cloud through the configured cloud endpoint. Called on Player Intelligence's own workers. */
public interface PlayerIntelSource {
    /** A lookup may be sent at all: this server is linked. Checked before anything is queued. Must not block. */
    boolean ready();

    /** Blocking. {@code full} also asks for the lists (names, punishments, servers) for at most five players. */
    Result lookup(List<UUID> uuids, boolean full);

    default void close() { }

    final class Result {
        public final List<PlayerReport> players;
        /** Seconds until pending sections are worth asking for again; -1 when nothing is pending. */
        public final int retryIn;
        public Result(List<PlayerReport> players, int retryIn) {
            this.players = Collections.unmodifiableList(new ArrayList<>(players)); this.retryIn = retryIn;
        }
    }
}
