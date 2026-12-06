package com.github.gerolndnr.connectionguard.core.geo;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GeoProviderParsingTest {
    @Test void ipApiChecksFailureBeforeReadingLocationFields() {
        assertFalse(IpApiGeoProvider.parse("192.0.2.1", JsonParser.parseString("{\"status\":\"fail\",\"message\":\"reserved range\"}").getAsJsonObject()).isPresent());
    }
    @Test void ipApiReadsSuccessfulLocation() {
        GeoResult result = IpApiGeoProvider.parse("192.0.2.1", JsonParser.parseString("{\"status\":\"success\",\"countryCode\":\"ZZ\",\"city\":\"Test City\",\"isp\":\"ISP $1\"}").getAsJsonObject()).get();
        assertEquals("ISP $1", result.getIspName());
    }
    @Test void proxyCheckDenialNeedsNoLocationFields() {
        assertFalse(ProxyCheckGeoProvider.parse("192.0.2.1", JsonParser.parseString("{\"status\":\"denied\"}").getAsJsonObject()).isPresent());
    }
    @Test void proxyCheckV3UsesLocationIsocodeAndCityAndReadsAsn() {
        GeoResult result = ProxyCheckGeoProvider.parseV3("192.0.2.1", JsonParser.parseString("{\"status\":\"ok\",\"192.0.2.1\":{\"location\":{\"isocode\":\"US\",\"city\":\"Ashburn\"},\"network\":{\"asn\":\"AS16509\",\"provider\":\"Fixture ISP\"}}}").getAsJsonObject()).get();
        assertEquals("US", result.getCountryName()); assertEquals("Ashburn", result.getCityName()); assertEquals(Long.valueOf(16509), result.getAsn());
        assertFalse(ProxyCheckGeoProvider.parseV3("192.0.2.1", JsonParser.parseString("{\"status\":\"ok\",\"192.0.2.1\":{\"location\":{\"isocode\":null}}}").getAsJsonObject()).isPresent());
    }
    @Test void ip2LocationReadsTheKeylessAnswerAndUsesTheAsNameAsNetwork() {
        // Shape of a keyless answer for 8.8.8.8 on 6 Dec 2026, with a documentation address.
        GeoResult result = Ip2LocationGeoProvider.parse("192.0.2.1", JsonParser.parseString("{\"ip\":\"192.0.2.1\",\"country_code\":\"US\",\"country_name\":\"United States of America\","
                + "\"region_name\":\"California\",\"city_name\":\"Mountain View\",\"latitude\":37.38605,\"longitude\":-122.08385,\"zip_code\":\"94043\",\"time_zone\":\"-08:00\","
                + "\"asn\":\"15169\",\"as\":\"Google LLC\",\"is_proxy\":false,\"message\":\"Limit to 1,000 queries per day.\"}").getAsJsonObject()).get();
        assertEquals("US", result.getCountryName()); assertEquals("Mountain View", result.getCityName());
        assertEquals("Google LLC", result.getIspName()); assertEquals(Long.valueOf(15169), result.getAsn());
    }
    @Test void ip2LocationPrefersIspAndTreatsDashesAsUnknown() {
        GeoResult result = Ip2LocationGeoProvider.parse("2001:db8::1", JsonParser.parseString("{\"ip\":\"2001:db8::1\",\"country_code\":\"DE\",\"city_name\":\"-\","
                + "\"isp\":\"Fixture Carrier\",\"asn\":\"-\",\"as\":\"Fixture AS\"}").getAsJsonObject()).get();
        assertEquals("DE", result.getCountryName()); assertEquals("Unknown", result.getCityName());
        assertEquals("Fixture Carrier", result.getIspName()); assertNull(result.getAsn());
    }
    @Test void ip2LocationWithoutACountryOrWithAnErrorHasNoResult() {
        assertFalse(Ip2LocationGeoProvider.parse("10.0.0.1", JsonParser.parseString("{\"ip\":\"10.0.0.1\",\"country_code\":null,\"city_name\":null,\"asn\":null,\"as\":null,\"is_proxy\":false}").getAsJsonObject()).isPresent());
        assertFalse(Ip2LocationGeoProvider.parse("192.0.2.1", JsonParser.parseString("{\"error\":{\"error_code\":10001,\"error_message\":\"Invalid IP address.\"}}").getAsJsonObject()).isPresent());
    }
    @Test void ip2LocationRejectsAnAnswerForAnotherAddress() {
        assertThrows(IllegalArgumentException.class, () -> Ip2LocationGeoProvider.parse("192.0.2.1",
                JsonParser.parseString("{\"ip\":\"192.0.2.2\",\"country_code\":\"US\"}").getAsJsonObject()));
    }
}
