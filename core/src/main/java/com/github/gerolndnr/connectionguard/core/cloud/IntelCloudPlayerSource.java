package com.github.gerolndnr.connectionguard.core.cloud;

import com.github.gerolndnr.connectionguard.core.player.PlayerIntelSource;
import com.github.gerolndnr.connectionguard.core.player.PlayerIntelUnavailable;
import com.github.gerolndnr.connectionguard.core.player.PlayerIntelUnavailable.Kind;
import com.github.gerolndnr.connectionguard.core.player.PlayerReport;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import okhttp3.*;
import okio.Buffer;
import okio.BufferedSource;
import okio.GzipSink;
import okio.Okio;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.TimeUnit;

/**
 * Player Intelligence reports from Intel Cloud, through the configured cloud endpoint (POST /v1/intel/lookup). The
 * install credential goes only to that endpoint, and only after the API confirmed this server is linked: an unlinked
 * server never sends a UUID. Own client with a larger answer limit than {@link CloudClient}: 100 reports per batch.
 */
public final class IntelCloudPlayerSource implements PlayerIntelSource {
    static final long MAX_RESPONSE = 1024 * 1024;
    private static final MediaType JSON = MediaType.get("application/json");
    private static final long NOT_LINKED_PAUSE = TimeUnit.MINUTES.toMillis(1), AGREEMENT_PAUSE = TimeUnit.MINUTES.toMillis(10);

    private final OkHttpClient http = new OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).callTimeout(10, TimeUnit.SECONDS)
            // A lookup only reads, so a retry on a pooled connection the server closed is safe.
            .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(true).build();

    @Override public boolean ready() { return CloudSync.intelAccess() != null; }

    @Override public Result lookup(List<UUID> uuids, boolean full) {
        CloudSync.IntelAccess access = CloudSync.intelAccess();
        if (access == null) throw new PlayerIntelUnavailable(Kind.NOT_LINKED, NOT_LINKED_PAUSE);
        if (uuids.isEmpty() || uuids.size() > (full ? 5 : 100)) throw new IllegalArgumentException("Invalid lookup size.");
        JsonObject body = new JsonObject();
        body.addProperty("protocol", 1);
        JsonArray list = new JsonArray();
        for (UUID uuid : uuids) list.add(uuid.toString());
        body.add("uuids", list);
        body.addProperty("detail", full ? "full" : "summary");
        Reply reply;
        try { reply = post(access, body); }
        catch (IOException unreachable) { throw new PlayerIntelUnavailable(Kind.FAILED, 0); }
        return answer(reply.status, reply.body, reply.retryAfter, uuids, System.currentTimeMillis());
    }

    /** Maps an HTTP answer of /v1/intel/lookup; package-private for tests. */
    static Result answer(int status, JsonObject body, long retryAfterHeader, List<UUID> asked, long now) {
        String error = body != null && body.has("error") && body.get("error").isJsonPrimitive() ? body.get("error").getAsString() : "";
        long retry = retryIn(body, retryAfterHeader);
        if (status == 200) return PlayerReport.parse(body, asked, now);
        if (status == 401 || error.equals("not_linked")) throw new PlayerIntelUnavailable(Kind.NOT_LINKED, NOT_LINKED_PAUSE);
        if (error.equals("agreement_required")) throw new PlayerIntelUnavailable(Kind.AGREEMENT_REQUIRED, Math.min(retry > 0 ? retry : AGREEMENT_PAUSE, AGREEMENT_PAUSE));
        if (status == 426 || error.equals("unsupported_protocol")) throw new PlayerIntelUnavailable(Kind.OUTDATED, TimeUnit.DAYS.toMillis(1));
        if (status == 429) throw new PlayerIntelUnavailable(Kind.RATE_LIMITED, retry > 0 ? retry : TimeUnit.SECONDS.toMillis(30));
        // A cloud without Intel Cloud (self-hosted, or an older API) answers 404 or intel_unavailable.
        if (status == 404 || error.equals("intel_unavailable")) throw new PlayerIntelUnavailable(Kind.UNAVAILABLE, retry > 0 ? retry : TimeUnit.HOURS.toMillis(1));
        throw new PlayerIntelUnavailable(Kind.FAILED, retry > 0 ? retry : 0);
    }

    private static long retryIn(JsonObject body, long header) {
        JsonElement value = body == null ? null : body.get("retry_in");
        if (value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()) {
            long seconds = value.getAsLong();
            if (seconds > 0 && seconds <= 86_400) return TimeUnit.SECONDS.toMillis(seconds);
        }
        return header > 0 ? header : 0;
    }

    private static final class Reply {
        final int status; final JsonObject body; final long retryAfter;
        Reply(int status, JsonObject body, long retryAfter) { this.status = status; this.body = body; this.retryAfter = retryAfter; }
    }

    private Reply post(CloudSync.IntelAccess access, JsonObject payload) throws IOException {
        Buffer gz = new Buffer();
        try (okio.BufferedSink sink = Okio.buffer(new GzipSink(gz))) { sink.writeUtf8(CloudClient.GSON.toJson(payload)); }
        Request request = new Request.Builder()
                .url(access.endpoint + "/v1/intel/lookup")
                .header("User-Agent", access.userAgent)
                .header("Content-Encoding", "gzip")
                .header("Authorization", access.bearer)
                .post(RequestBody.create(gz.readByteString(), JSON)).build();
        try (Response response = http.newCall(request).execute()) {
            ResponseBody body = response.body();
            JsonObject json = null;
            if (body != null) {
                BufferedSource source = body.source();
                if (source.request(MAX_RESPONSE + 1)) throw new IOException("Intel Cloud response too large.");
                String text = source.getBuffer().readUtf8();
                try { json = CloudClient.GSON.fromJson(text, JsonObject.class); } catch (RuntimeException notJson) { json = null; }
            }
            long retryAfter = 0;
            String header = response.header("Retry-After");
            if (header != null && header.matches("[0-9]{1,5}")) retryAfter = TimeUnit.SECONDS.toMillis(Long.parseLong(header));
            return new Reply(response.code(), json, retryAfter);
        }
    }

    @Override public void close() {
        http.dispatcher().cancelAll(); http.dispatcher().executorService().shutdownNow(); http.connectionPool().evictAll();
    }
}
