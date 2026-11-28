package com.github.gerolndnr.connectionguard.core.cloud;

import com.github.gerolndnr.connectionguard.core.player.PlayerIntelUploads;
import com.google.gson.JsonObject;
import java.io.IOException;

/**
 * Player Intelligence contributions to this install's own cloud endpoint (POST /v1/intel/contributions), only after
 * the cloud API confirmed this server is linked. Never part of /v1/sync.
 */
final class IntelCloudContributionSink implements PlayerIntelUploads.Sink {
    private final IntelCloudHttp http = new IntelCloudHttp();

    @Override public boolean ready() { return CloudSync.intelAccess() != null; }

    @Override public PlayerIntelUploads.Reply send(JsonObject request) throws IOException {
        CloudSync.IntelAccess access = CloudSync.intelAccess();
        if (access == null) return new PlayerIntelUploads.Reply(401, null, 0);
        IntelCloudHttp.Reply reply = http.post(access, "/v1/intel/contributions", request);
        return new PlayerIntelUploads.Reply(reply.status, reply.body, reply.retryAfterMillis);
    }

    @Override public void close() { http.close(); }
}
