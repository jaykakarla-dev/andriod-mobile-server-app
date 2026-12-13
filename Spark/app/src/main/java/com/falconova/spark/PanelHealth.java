package com.falconova.spark;

/** Keep checking after a warning so a slow panel can recover on its own. */
final class PanelHealth {
    enum Event { NONE, ONLINE, UNAVAILABLE, DELAYED }
    private static final long FIRST_START_MS = 180_000L;
    private boolean online, warned;
    private long since;

    PanelHealth(long now) { since = now; }

    Event observe(long now, String status) {
        boolean ok = status != null &&
                status.matches("HTTP/1\\.[01] (200|301|302|303|307|308)( .*)?");
        if (ok) {
            if (online) return Event.NONE;
            online = true;
            warned = false;
            return Event.ONLINE;
        }
        if (online) {
            online = false;
            warned = true;
            return Event.UNAVAILABLE;
        }
        if (!warned && now - since >= FIRST_START_MS) {
            warned = true;
            return Event.DELAYED;
        }
        return Event.NONE;
    }
}
