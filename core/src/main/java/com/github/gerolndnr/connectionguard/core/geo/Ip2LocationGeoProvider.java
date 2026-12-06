package com.github.gerolndnr.connectionguard.core.geo;

import com.github.gerolndnr.connectionguard.core.http.DetectionFields;
import com.github.gerolndnr.connectionguard.core.http.ProviderHttp;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import okhttp3.HttpUrl;
import okhttp3.Request;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * IP2Location.io country lookups over HTTPS: 1,000 a day without a key, 50,000 a month with a free key.
 * Country only: the free and keyless plans report open proxies alone, so this never votes on VPNs.
 */
public class Ip2LocationGeoProvider implements GeoProvider {
    static final String ENDPOINT = "https://api.ip2location.io/";
    // Transient: adding or changing a key keeps cached answers, which do not depend on it.
    private final transient String apiKey;
    private final transient String endpoint;

    public Ip2LocationGeoProvider(String apiKey) { this(apiKey, ENDPOINT); }
    Ip2LocationGeoProvider(String apiKey, String endpoint) {
        this.apiKey = apiKey == null ? "" : apiKey.trim(); this.endpoint = endpoint;
    }
    public boolean keyed() { return !apiKey.isEmpty(); }

    @Override
    public CompletableFuture<Optional<GeoResult>> getGeoResult(String ipAddress) {
        return ProviderHttp.submit(() -> {
            try {
                HttpUrl url = HttpUrl.get(endpoint).newBuilder().addQueryParameter("ip", ipAddress).addQueryParameter("format", "json").build();
                Request.Builder request = new Request.Builder().url(url);
                // The documented header keeps the key out of URLs.
                if (keyed()) request.header("Authorization", "Bearer " + apiKey);
                Optional<JsonObject> json = ProviderHttp.readJson(request.build(), "Ip2LocationGeoProvider");
                return json.isPresent() ? parse(ipAddress, json.get()) : Optional.empty();
            } catch (RuntimeException failure) {
                throw ProviderHttp.failure(failure);
            }
        });
    }

    static Optional<GeoResult> parse(String ipAddress, JsonObject json) {
        if (json.has("error")) return Optional.empty();
        DetectionFields.address(json, "ip", ipAddress);
        String country = known(DetectionFields.text(json, "country_code"));
        // Reserved and unrouted addresses come back with null fields.
        if (country == null) return Optional.empty();
        String city = known(DetectionFields.text(json, "city_name"));
        // isp exists from the Starter plan; free and keyless answers name the network's AS instead.
        String isp = known(DetectionFields.text(json, "isp"));
        if (isp == null) isp = known(DetectionFields.text(json, "as"));
        GeoResult result = new GeoResult(ipAddress, country, city == null ? "Unknown" : city, isp == null ? "Unknown" : isp);
        JsonElement asn = json.get("asn");
        if (!(asn != null && asn.isJsonPrimitive() && asn.getAsString().trim().equals("-"))) result.setAsn(DetectionFields.asn(json, "asn", false));
        return Optional.of(result);
    }

    /** IP2Location writes "-" where it has no value. */
    private static String known(String value) { return value == null || value.equals("-") ? null : value; }
}
