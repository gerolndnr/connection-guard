// SPDX-License-Identifier: AGPL-3.0-or-later
package com.github.gerolndnr.connectionguard.addons.libertybans;

import com.github.gerolndnr.connectionguard.api.v1.*;
import java.lang.reflect.*;
import java.time.Instant;
import java.util.*;

/**
 * LibertyBans 1.1.4 punishments for Player Intelligence: PostPunishEvent and PostPardonEvent on its Omnibus event bus,
 * read through public API getters and handed to Connection Guard's punishment feed. Read-only: no punishment is
 * created, changed or looked up, and nothing is sent while the guard's contributions are off. Address-only victims
 * name no account and are not reported. The reason is classified by Connection Guard and never leaves the server.
 */
public final class LibertyBansFeed implements AutoCloseable {
    private static final UUID WILDCARD = new UUID(0, 0);
    private final ClassLoader nativeLoader;
    private final PunishmentFeed feed;
    private final Object bus;
    private final Method unregister;
    private final List<Object> listeners = new ArrayList<>();

    /** Package-private for tests, which hand in the feed and no event bus. */
    LibertyBansFeed(ClassLoader nativeLoader, PunishmentFeed feed, Object bus, Method unregister) {
        this.nativeLoader = nativeLoader; this.feed = feed; this.bus = bus; this.unregister = unregister;
    }

    /** Null when the native API is unavailable; the admission hook is not affected either way. */
    public static LibertyBansFeed start(ClassLoader nativeLoader) {
        if (nativeLoader == null) return null;
        PunishmentFeed feed = null;
        try {
            Object omnibus = Class.forName("space.arim.omnibus.OmnibusProvider", true, nativeLoader).getMethod("getOmnibus").invoke(null);
            Object bus = Class.forName("space.arim.omnibus.Omnibus", true, nativeLoader).getMethod("getEventBus").invoke(omnibus);
            Class<?> busType = Class.forName("space.arim.omnibus.events.EventBus", true, nativeLoader);
            Class<?> consumer = Class.forName("space.arim.omnibus.events.EventConsumer", true, nativeLoader);
            Class<?> listenerType = Class.forName("space.arim.omnibus.events.RegisteredListener", true, nativeLoader);
            Method register = busType.getMethod("registerListener", Class.class, byte.class, consumer);
            feed = ConnectionGuardApi.registerPunishmentFeed("libertybans");
            LibertyBansFeed started = new LibertyBansFeed(nativeLoader, feed, bus, busType.getMethod("unregisterListener", listenerType));
            started.listen(register, consumer, "space.arim.libertybans.api.event.PostPunishEvent", true);
            started.listen(register, consumer, "space.arim.libertybans.api.event.PostPardonEvent", false);
            return started;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            if (feed != null) feed.close();
            return null;
        }
    }

    private void listen(Method register, Class<?> consumer, String event, boolean punished) throws ReflectiveOperationException {
        Class<?> type = Class.forName(event, true, nativeLoader);
        Object handler = Proxy.newProxyInstance(consumer.getClassLoader(), new Class<?>[]{consumer}, (proxy, method, args) -> {
            switch (method.getName()) {
                case "accept": try { if (punished) issued(args[0]); else pardoned(args[0]); } catch (RuntimeException | LinkageError ignored) { /* never disturb LibertyBans */ } return null;
                case "equals": return proxy == args[0];
                case "hashCode": return System.identityHashCode(proxy);
                case "toString": return "ConnectionGuard Player Intelligence feed";
                default: return null;
            }
        });
        // Highest priority: post events are not cancellable, and this listener only reads.
        listeners.add(register.invoke(bus, type, (byte) 95, handler));
    }

    private static Object get(Object target, String method) throws ReflectiveOperationException {
        return target.getClass().getMethod(method).invoke(target);
    }
    private Object api(String type, Object target, String method) throws ReflectiveOperationException {
        return Class.forName("space.arim.libertybans.api." + type, true, nativeLoader).getMethod(method).invoke(target);
    }

    void issued(Object event) throws ReflectiveOperationException {
        Object punishment = api("event.PostPunishEvent", event, "getPunishment");
        Object victim = api("punish.PunishmentBase", punishment, "getVictim");
        String victimType = String.valueOf(api("Victim", victim, "getType"));
        if (!victimType.equals("PLAYER") && !victimType.equals("COMPOSITE")) return;
        Object uuid = api(victimType.equals("PLAYER") ? "PlayerVictim" : "CompositeVictim", victim, "getUUID");
        if (!(uuid instanceof UUID) || WILDCARD.equals(uuid)) return;
        PunishmentRecord.Type type;
        try { type = PunishmentRecord.Type.valueOf(String.valueOf(api("punish.PunishmentBase", punishment, "getType"))); }
        catch (IllegalArgumentException unknown) { return; }
        Object start = api("punish.Punishment", punishment, "getStartDate");
        Object end = api("punish.Punishment", punishment, "getEndDate");
        boolean permanent = Boolean.TRUE.equals(api("punish.Punishment", punishment, "isPermanent"));
        if (!(start instanceof Instant)) return;
        long expires = permanent || !(end instanceof Instant) || type == PunishmentRecord.Type.KICK ? 0 : ((Instant) end).toEpochMilli();
        Object reason = api("punish.PunishmentBase", punishment, "getReason");
        feed.issued(PunishmentRecord.builder("punishments:" + api("punish.Punishment", punishment, "getIdentifier"), (UUID) uuid, type)
                .reason(reason == null ? null : reason.toString()).issuedAt(((Instant) start).toEpochMilli()).expiresAt(expires)
                .ipBan(victimType.equals("COMPOSITE")).build());
    }

    void pardoned(Object event) throws ReflectiveOperationException {
        Object punishment = api("event.PostPardonEvent", event, "getPunishment");
        if (Boolean.TRUE.equals(api("punish.Punishment", punishment, "isExpired"))) return;
        feed.revoked("punishments:" + api("punish.Punishment", punishment, "getIdentifier"), System.currentTimeMillis());
    }

    @Override public void close() {
        for (Object listener : listeners) {
            if (unregister == null) break;
            try { unregister.invoke(bus, listener); } catch (ReflectiveOperationException | RuntimeException | LinkageError gone) { /* LibertyBans stopped */ }
        }
        listeners.clear();
        feed.close();
    }
}
