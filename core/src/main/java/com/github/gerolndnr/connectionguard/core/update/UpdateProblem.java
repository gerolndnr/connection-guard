package com.github.gerolndnr.connectionguard.core.update;

import java.io.IOException;

/** A failure the operator reads: a message key (a clause without a final period, see update.problem.*) and its arguments. */
final class UpdateProblem extends IOException {
    final String key;
    final transient Object[] args;

    UpdateProblem(String key, Object... args) {
        super(key);
        this.key = key; this.args = args;
    }
}
