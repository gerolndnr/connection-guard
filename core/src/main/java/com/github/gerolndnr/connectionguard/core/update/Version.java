package com.github.gerolndnr.connectionguard.core.update;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A release version: MAJOR.MINOR.PATCH with an optional pre-release (-beta.N, -rc.N). A running development build
 * (-SNAPSHOT) sorts before the release of the same number, so 0.6.3-SNAPSHOT is offered 0.6.3.
 */
public final class Version implements Comparable<Version> {
    private static final Pattern RELEASE = Pattern.compile("([0-9]{1,4})\\.([0-9]{1,4})\\.([0-9]{1,4})(?:-(beta|rc)\\.([0-9]{1,3}))?");
    private static final Pattern RUNNING = Pattern.compile("([0-9]{1,4})\\.([0-9]{1,4})\\.([0-9]{1,4})(?:-(beta|rc)\\.([0-9]{1,3})|-(SNAPSHOT))?");
    private final int major, minor, patch, stage, number;
    private final String text;

    private Version(int major, int minor, int patch, int stage, int number, String text) {
        this.major = major; this.minor = minor; this.patch = patch; this.stage = stage; this.number = number; this.text = text;
    }

    /** A published release; rejects development builds and anything else. */
    public static Version parse(String text) {
        Matcher m = text == null ? null : RELEASE.matcher(text);
        if (m == null || !m.matches()) throw new IllegalArgumentException("Invalid release version.");
        return of(m, text);
    }

    /** The version a server runs, which may be a development build; null when it cannot be compared. */
    public static Version running(String text) {
        Matcher m = text == null ? null : RUNNING.matcher(text);
        if (m == null || !m.matches()) return null;
        if (m.group(6) != null) return new Version(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)), 0, 0, text);
        return of(m, text);
    }

    private static Version of(Matcher m, String text) {
        int stage = m.group(4) == null ? 3 : m.group(4).equals("rc") ? 2 : 1;
        int number = m.group(5) == null ? 0 : Integer.parseInt(m.group(5));
        return new Version(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)), stage, number, text);
    }

    public boolean prerelease() { return stage < 3; }

    @Override public int compareTo(Version other) {
        int c = Integer.compare(major, other.major);
        if (c == 0) c = Integer.compare(minor, other.minor);
        if (c == 0) c = Integer.compare(patch, other.patch);
        if (c == 0) c = Integer.compare(stage, other.stage);
        if (c == 0) c = Integer.compare(number, other.number);
        return c;
    }

    public boolean newerThan(Version other) { return compareTo(other) > 0; }
    @Override public boolean equals(Object o) { return o instanceof Version && compareTo((Version) o) == 0; }
    @Override public int hashCode() { return ((major * 1000 + minor) * 1000 + patch) * 10 + stage + number * 31; }
    @Override public String toString() { return text; }
}
