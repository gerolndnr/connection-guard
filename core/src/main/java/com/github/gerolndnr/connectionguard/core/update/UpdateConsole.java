package com.github.gerolndnr.connectionguard.core.update;

/** Where update facts are shown in the console. The startup presentation decides when and how; Updates states facts. */
public interface UpdateConsole {
    /** Known at start, before the network was asked: what changed since the last run and what the cached list offers. */
    void startup(Updates.Startup facts);
    /** A check found a newer release after the startup line was printed (once per version and process). */
    void available(Updates.Offer offer);
    /** An update was prepared on its own (updates.auto); it loads at the next restart. */
    void prepared(String version, String mechanismKey);
}
