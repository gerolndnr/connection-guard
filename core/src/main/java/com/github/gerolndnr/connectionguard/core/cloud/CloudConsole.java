package com.github.gerolndnr.connectionguard.core.cloud;

/**
 * Where the Cloud link reports what the console should show. The presentation (StartupConsole) decides when and how:
 * CloudSync only states facts. Calls arrive on the Cloud worker or the platform's startup thread, never on a login.
 */
public interface CloudConsole {
    /** The Cloud is switched off; reason names the switch (e.g. "cloud.enabled: false"). */
    void off(String reason);
    /** The Cloud link started. privacyNotice: the one-time disclosure of what is sent is due on this server. */
    void on(String host, boolean privacyNotice, boolean errorReports);
    /** This server is not linked; its personal link (with the code, marked src=console) is now available or changed. */
    void link(String url);
    /** This server is linked. justLinked: it was linked while running, as opposed to found linked at start. */
    void linked(String networkName, boolean justLinked);
}
