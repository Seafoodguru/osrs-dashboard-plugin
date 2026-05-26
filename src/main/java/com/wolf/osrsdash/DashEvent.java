package com.wolf.osrsdash;

import java.util.HashMap;
import java.util.Map;

/*
 * One event in the backend's ingest contract:
 *   { type, event_ts, payload }
 * The backend derives `account` from the token, so it is NOT sent.
 *
 * Gson serializes the public fields directly. payload is a free-form
 * map so each event type can carry its own shape.
 */
public class DashEvent
{
    public String type;
    public long event_ts;
    public Map<String, Object> payload;

    private DashEvent(String type)
    {
        this.type = type;
        this.event_ts = System.currentTimeMillis();
        this.payload = new HashMap<>();
    }

    public static DashEvent xp(String skill, long xp)
    {
        DashEvent e = new DashEvent("xp");
        e.payload.put("skill", skill);
        e.payload.put("xp", xp);
        return e;
    }

    public static DashEvent kill(String boss, int kc)
    {
        DashEvent e = new DashEvent("kill");
        e.payload.put("boss", boss);
        if (kc > 0)
        {
            e.payload.put("kc", kc);
        }
        return e;
    }

    public static DashEvent session(String action)
    {
        DashEvent e = new DashEvent("session");
        e.payload.put("action", action); // "start" | "end"
        return e;
    }
}
