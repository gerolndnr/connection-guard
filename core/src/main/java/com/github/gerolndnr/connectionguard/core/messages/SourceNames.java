package com.github.gerolndnr.connectionguard.core.messages;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** The name an operator knows a detection source by, instead of its internal ID ("vpn.zowi", "ProxyCheckVpnProvider#2"). */
public final class SourceNames {
    private static final Map<String, String> KNOWN = new LinkedHashMap<>();
    static {
        KNOWN.put("connectionguard-intel", "Connection Guard Intel");
        KNOWN.put("ipqualityscore", "IPQualityScore");
        KNOWN.put("proxycheck", "ProxyCheck");
        KNOWN.put("blackbox", "Blackbox");
        KNOWN.put("ipquery", "ipquery.io");
        KNOWN.put("ipcheck", "IPCheck");
        KNOWN.put("iphub", "IPHub");
        KNOWN.put("vpnapi", "vpnapi.io");
        KNOWN.put("ipapi", "IP-API");
        KNOWN.put("zowi", "Zowi");
    }
    private SourceNames() { }

    public static String of(String id) {
        if (id == null || id.isEmpty()) return "";
        String name = Lines.clean(id).replaceFirst("#[0-9]+$", "");
        if (name.startsWith("vpn.") || name.startsWith("geo.")) name = name.substring(4);
        if (name.equals("tor") || name.endsWith(".tor")) return "Tor exit list";
        if (name.startsWith("extension.")) return name.substring("extension.".length());
        String key = name.toLowerCase(Locale.ROOT).replaceAll("(vpn|geo)provider$", "").replace("-", "").replace("_", "");
        if (key.equals("connectionguardintel")) return KNOWN.get("connectionguard-intel");
        for (Map.Entry<String, String> known : KNOWN.entrySet()) if (key.equals(known.getKey().replace("-", ""))) return known.getValue();
        return name;
    }
}
