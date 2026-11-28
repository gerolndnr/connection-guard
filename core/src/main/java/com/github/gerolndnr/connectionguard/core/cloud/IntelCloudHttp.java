package com.github.gerolndnr.connectionguard.core.cloud;

import com.google.gson.JsonObject;
import okhttp3.*;
import okio.Buffer;
import okio.BufferedSource;
import okio.GzipSink;
import okio.Okio;
import java.io.IOException;
import java.util.concurrent.TimeUnit;

/**
 * Intel Cloud calls through this install's own cloud endpoint, with the install credential, gzip and no redirects.
 * Own client with a larger answer limit than {@link CloudClient}: a lookup answers up to 100 reports.
 */
final class IntelCloudHttp {
    static final long MAX_RESPONSE = 1024 * 1024;
    private static final MediaType JSON = MediaType.get("application/json");

    static final class Reply {
        final int status; final JsonObject body; final long retryAfterMillis;
        Reply(int status, JsonObject body, long retryAfterMillis) { this.status = status; this.body = body; this.retryAfterMillis = retryAfterMillis; }
    }

    // Lookups only read, and a retried contribution batch keeps its batch_id, so a retry on a closed pooled connection is safe.
    private final OkHttpClient http = new OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).callTimeout(10, TimeUnit.SECONDS)
            .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(true).build();

    Reply post(CloudSync.IntelAccess access, String path, JsonObject payload) throws IOException {
        Buffer gz = new Buffer();
        try (okio.BufferedSink sink = Okio.buffer(new GzipSink(gz))) { sink.writeUtf8(CloudClient.GSON.toJson(payload)); }
        Request request = new Request.Builder()
                .url(access.endpoint + path)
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

    void close() {
        http.dispatcher().cancelAll(); http.dispatcher().executorService().shutdownNow(); http.connectionPool().evictAll();
    }
}
