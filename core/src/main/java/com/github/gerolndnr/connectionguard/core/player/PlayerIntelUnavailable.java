package com.github.gerolndnr.connectionguard.core.player;

import java.util.Locale;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

/** Why no report could be had right now. Carries no message text from the server. */
public final class PlayerIntelUnavailable extends RuntimeException {
    public enum Kind {
        /** This server is not linked (or the cloud link is off): nothing was sent. */
        NOT_LINKED,
        /** No owner or admin of the network accepted the terms that cover Player Intelligence yet. */
        AGREEMENT_REQUIRED,
        /** The configured cloud endpoint has no Intel Cloud (self-hosted) or it is switched off. */
        UNAVAILABLE,
        RATE_LIMITED,
        /** A join wave larger than the local queue; these accounts stay unchecked until they join again. */
        OVERLOADED,
        /** Intel Cloud no longer speaks this plugin's protocol version. */
        OUTDATED,
        /** Network error, timeout or an answer that did not parse. */
        FAILED;
        public String id() { return name().toLowerCase(Locale.ROOT).replace('_', '-'); }
    }

    public final Kind kind;
    public final long retryAfterMillis;

    public PlayerIntelUnavailable(Kind kind, long retryAfterMillis) {
        super(kind.name(), null, false, false);
        this.kind = kind; this.retryAfterMillis = Math.max(0, retryAfterMillis);
    }

    public static Kind kind(Throwable error) {
        Throwable cause = error;
        while ((cause instanceof CompletionException || cause instanceof ExecutionException) && cause.getCause() != null) cause = cause.getCause();
        return cause instanceof PlayerIntelUnavailable ? ((PlayerIntelUnavailable) cause).kind : Kind.FAILED;
    }
}
