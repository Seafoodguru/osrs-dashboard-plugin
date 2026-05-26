package com.wolf.osrsdash;

import com.google.inject.Provides;
import java.util.EnumMap;
import java.util.Map;
import javax.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Skill;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.StatChanged;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.task.Schedule;
import okhttp3.OkHttpClient;

/*
 * OSRS Dashboard companion plugin.
 *
 * Captures three things and POSTs them to the dashboard backend:
 *   - xp:      per-skill XP, on StatChanged (deltas + a login snapshot)
 *   - kill:    boss kill counts, parsed from game chat
 *   - session: login / logout boundaries
 *
 * The plugin sends only raw facts. All interpretation (XP/hr, dry
 * streaks, projections, competition gains) happens in the backend.
 */
@Slf4j
@PluginDescriptor(
    name = "OSRS Dashboard",
    description = "Sends XP, boss KC and session data to your dashboard backend",
    tags = {"dashboard", "ironman", "tracker", "xp"}
)
public class OsrsDashPlugin extends Plugin
{
    @Inject
    private Client client;

    @Inject
    private OsrsDashConfig config;

    @Inject
    private OkHttpClient okHttpClient;

    private DashSender sender;

    // Last XP seen per skill — lets us skip no-op StatChanged events
    // and avoid sending duplicate snapshots.
    private final Map<Skill, Integer> lastXp = new EnumMap<>(Skill.class);

    // Guards the once-per-login full snapshot.
    private boolean snapshotSent = false;

    @Override
    protected void startUp()
    {
        sender = new DashSender(okHttpClient);
        applyConfig();
        log.debug("OSRS Dashboard plugin started");
    }

    @Override
    protected void shutDown()
    {
        if (sender != null)
        {
            sender.flush(); // best-effort final flush
        }
        lastXp.clear();
        snapshotSent = false;
        log.debug("OSRS Dashboard plugin stopped");
    }

    private void applyConfig()
    {
        sender.configure(config.backendUrl(), config.ingestToken());
    }

    @Provides
    OsrsDashConfig provideConfig(ConfigManager configManager)
    {
        return configManager.getConfig(OsrsDashConfig.class);
    }

    // ---- session boundaries + login snapshot --------------------------

    @Subscribe
    public void onGameStateChanged(GameStateChanged event)
    {
        if (!config.enabled())
        {
            return;
        }
        GameState state = event.getGameState();

        if (state == GameState.LOGGED_IN)
        {
            if (!snapshotSent)
            {
                // A fresh login: open a session and send a full XP
                // snapshot of every skill. This guarantees the backend
                // has a competition baseline even if you barely play.
                sender.enqueue(DashEvent.session("start"));
                sendFullSnapshot();
                snapshotSent = true;
            }
        }
        else if (state == GameState.LOGIN_SCREEN || state == GameState.HOPPING)
        {
            if (snapshotSent)
            {
                sender.enqueue(DashEvent.session("end"));
                sender.flush(); // push the session end promptly
                snapshotSent = false;
            }
        }
    }

    /** Queue an xp event for every skill — the login baseline. */
    private void sendFullSnapshot()
    {
        for (Skill skill : Skill.values())
        {
            // OVERALL is a derived total, not a real skill — skip it.
            // (Guarded by name so it works whether or not the enum
            // includes it in this client version.)
            if ("Overall".equalsIgnoreCase(skill.getName()))
            {
                continue;
            }
            int xp = client.getSkillExperience(skill);
            lastXp.put(skill, xp);
            sender.enqueue(DashEvent.xp(skill.getName(), xp));
        }
    }

    // ---- XP tracking --------------------------------------------------

    @Subscribe
    public void onStatChanged(StatChanged event)
    {
        if (!config.enabled())
        {
            return;
        }
        Skill skill = event.getSkill();
        int xp = event.getXp();

        // StatChanged also fires for temporary boosts/drains where XP
        // is unchanged — only send when total XP actually moved.
        Integer prev = lastXp.get(skill);
        if (prev != null && prev == xp)
        {
            return;
        }
        lastXp.put(skill, xp);
        sender.enqueue(DashEvent.xp(skill.getName(), xp));
    }

    // ---- boss kill counts ---------------------------------------------

    @Subscribe
    public void onChatMessage(ChatMessage event)
    {
        if (!config.enabled())
        {
            return;
        }
        KillCountParser.Result kc = KillCountParser.parse(event.getMessage());
        if (kc != null)
        {
            // The chat KC is authoritative — send it as-is so the
            // backend stores the true count, not an inferred one.
            sender.enqueue(DashEvent.kill(kc.boss, kc.kc));
        }
    }

    // ---- scheduled flush ----------------------------------------------

    // RuneLite calls @Schedule methods on a timer. We flush every 10s;
    // the configured flushSeconds is advisory for future tuning.
    @Schedule(period = 10, unit = java.time.temporal.ChronoUnit.SECONDS)
    public void scheduledFlush()
    {
        if (sender != null && config.enabled())
        {
            applyConfig(); // pick up any settings-panel changes
            sender.flush();
        }
    }
}
