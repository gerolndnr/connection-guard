package com.github.gerolndnr.connectionguard.core.cloud;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ProbeSettingsTest {
    private static JsonObject response(String json) { return new Gson().fromJson(json, JsonObject.class); }

    @AfterEach void reset() { CloudSync.applyProbeSettings(response("{\"probe\":{\"session_check\":1}}")); }

    @Test void theCloudSetsTheSessionCheckShareAndAbsentOrInvalidValuesKeepTheLastOne() {
        assertEquals(1.0, CloudSync.probeSessionShare());
        CloudSync.applyProbeSettings(response("{\"probe\":{\"session_check\":0.25}}"));
        assertEquals(0.25, CloudSync.probeSessionShare());
        CloudSync.applyProbeSettings(response("{\"next_sync_in\":60}"));
        CloudSync.applyProbeSettings(response("{\"probe\":null}"));
        CloudSync.applyProbeSettings(response("{\"probe\":{\"session_check\":\"off\"}}"));
        CloudSync.applyProbeSettings(response("{\"probe\":{\"session_check\":1.5}}"));
        CloudSync.applyProbeSettings(response("{\"probe\":{\"session_check\":-1}}"));
        assertEquals(0.25, CloudSync.probeSessionShare());
        CloudSync.applyProbeSettings(response("{\"probe\":{\"session_check\":0}}"));
        assertEquals(0.0, CloudSync.probeSessionShare());
    }
}
