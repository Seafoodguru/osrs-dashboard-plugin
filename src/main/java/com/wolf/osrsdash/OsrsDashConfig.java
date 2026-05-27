package com.wolf.osrsdash;

import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;

/*
 * Settings panel for the plugin. RuneLite renders each @ConfigItem
 * automatically under Settings -> OSRS Dashboard.
 */
@ConfigGroup("osrsdash")
public interface OsrsDashConfig extends Config
{
    @ConfigItem(
        keyName = "backendUrl",
        name = "Backend URL",
        description = "Base URL of the dashboard backend, e.g. https://osrs.gougefam.com",
        position = 1
    )
    default String backendUrl()
    {
        return "http://localhost:4100";
    }

    @ConfigItem(
        keyName = "ingestToken",
        name = "Ingest Token",
        description = "Your personal token from /api/groups/join. Shown once — paste it here.",
        secret = true,
        position = 2
    )
    default String ingestToken()
    {
        return "";
    }

    @ConfigItem(
        keyName = "flushSeconds",
        name = "Flush interval (s)",
        description = "How often buffered events are sent to the backend.",
        position = 3
    )
    default int flushSeconds()
    {
        return 30;
    }

    @ConfigItem(
        keyName = "enabled",
        name = "Send data",
        description = "Master switch — turn off to stop sending entirely.",
        position = 4
    )
    default boolean enabled()
    {
        return true;
    }

    @ConfigItem(
        keyName = "minLootValue",
        name = "Min loot value (gp)",
        description = "Only send a loot event when a single item in the drop is worth at least this many coins. "
            + "Keeps noise down — bones and herbs won't trigger dry-streak records. Default 50,000.",
        position = 5
    )
    default int minLootValue()
    {
        return 50_000;
    }
}
