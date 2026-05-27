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

    /**
     * A notable loot drop from an NPC. Sent when a single item in the
     * drop clears the configured minimum-value threshold.
     *
     * @param npcName  name of the NPC (e.g. "Vorkath")
     * @param item     display name of the most valuable item
     * @param value    total stack value in coins (0 = unknown)
     * @param qty      quantity of that item
     */
    public static DashEvent loot(String npcName, String item, long value, int qty)
    {
        DashEvent e = new DashEvent("loot");
        e.payload.put("boss", npcName);
        e.payload.put("item", item);
        if (value > 0)
        {
            e.payload.put("value", value);
        }
        if (qty > 1)
        {
            e.payload.put("qty", qty);
        }
        return e;
    }

    /**
     * A quest completion. Sent once when the "Quest Complete!" screen fires.
     *
     * @param questName  name of the completed quest
     */
    public static DashEvent quest(String questName)
    {
        DashEvent e = new DashEvent("quest");
        e.payload.put("quest", questName);
        return e;
    }
}
