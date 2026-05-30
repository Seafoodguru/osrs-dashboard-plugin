package com.wolf.osrsdash;

import com.google.gson.Gson;
import com.google.inject.Provides;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import javax.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.ItemComposition;
import net.runelite.api.Quest;
import net.runelite.api.QuestState;
import net.runelite.api.Skill;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.StatChanged;
import net.runelite.api.events.VarbitChanged;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.NpcLootReceived;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.ItemStack;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.task.Schedule;
import okhttp3.OkHttpClient;

/*
 * OSRS Dashboard companion plugin.
 *
 * Captures five event types and POSTs them to the dashboard backend:
 *   - xp:      per-skill XP, on StatChanged (deltas + a login snapshot)
 *   - kill:    boss kill counts, parsed from game chat
 *   - loot:    notable drops (≥ minLootValue gp), on NpcLootReceived
 *   - quest:   quest completions, detected by watching Quest state
 *              transition to FINISHED (RuneLite has no completion event)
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

    @Inject
    private ItemManager itemManager;

    @Inject
    private Gson gson;

    private DashSender sender;

    // Last XP seen per skill — lets us skip no-op StatChanged events
    // and avoid sending duplicate snapshots.
    private final Map<Skill, Integer> lastXp = new EnumMap<>(Skill.class);

    // Guards the once-per-login full snapshot.
    private boolean snapshotSent = false;

    // Quest tracking. RuneLite has no quest-completion event, so we watch
    // for a quest's state transitioning to FINISHED. On login we record
    // the already-finished set silently (the baseline) so we only ever
    // send quests completed during this session. A VarbitChanged marks a
    // rescan pending; the next GameTick does the (cheap) scan on the
    // client thread.
    private final Set<Quest> finishedQuests = new HashSet<>();
    private boolean questBaselineDone = false;
    private boolean questCheckPending = false;

    @Override
    protected void startUp()
    {
        sender = new DashSender(okHttpClient, gson);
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
        finishedQuests.clear();
        questBaselineDone = false;
        questCheckPending = false;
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
                // Re-establish the quest baseline for this login. Quest
                // varbits load shortly after LOGGED_IN, so defer the scan
                // to the next GameTick rather than reading them now.
                questBaselineDone = false;
                questCheckPending = true;
            }
        }
        else if (state == GameState.LOGIN_SCREEN || state == GameState.HOPPING)
        {
            if (snapshotSent)
            {
                sender.enqueue(DashEvent.session("end"));
                sender.flush(); // push the session end promptly
                snapshotSent = false;
                questBaselineDone = false;
                questCheckPending = false;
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

    // ---- loot drops ---------------------------------------------------

    // Fires when an NPC's loot appears on the ground after a kill.
    // We scan the items, find the most valuable one, and record a loot
    // event if it clears the user-configured threshold. This avoids
    // spamming the backend with bones and herbs while still capturing
    // notable drops for dry-streak tracking.
    @Subscribe
    public void onNpcLootReceived(NpcLootReceived event)
    {
        if (!config.enabled())
        {
            return;
        }

        String npcName = event.getNpc().getName();
        if (npcName == null || npcName.isEmpty())
        {
            return;
        }

        Collection<ItemStack> items = event.getItems();
        String bestItem = null;
        long bestValue = 0;
        int bestQty = 1;

        for (ItemStack stack : items)
        {
            int id = stack.getId();
            int qty = stack.getQuantity();

            // Unnote noted items — getItemPrice() needs the base item ID.
            ItemComposition comp = itemManager.getItemComposition(id);
            if (comp.getNote() != -1)
            {
                // getNote() != -1 means this is the noted form; the linked
                // item is the tradeable base item.
                id = comp.getLinkedNoteId();
                comp = itemManager.getItemComposition(id);
            }

            long unitPrice = itemManager.getItemPrice(id);
            long stackValue = unitPrice * qty;

            if (stackValue > bestValue)
            {
                bestValue = stackValue;
                bestItem = comp.getName();
                bestQty = qty;
            }
        }

        // Only send if the best item clears the configured threshold.
        if (bestItem != null && bestValue >= config.minLootValue())
        {
            sender.enqueue(DashEvent.loot(npcName, bestItem, bestValue, bestQty));
            log.debug("osrs-dash loot: {} dropped {} x{} ({}gp) from {}",
                client.getLocalPlayer().getName(), bestItem, bestQty, bestValue, npcName);
        }
    }

    // ---- quest completions --------------------------------------------

    // RuneLite exposes no quest-completion event, so we detect it by
    // watching quest state. A VarbitChanged fires whenever a varbit/varp
    // moves (quest progress is stored in these), so we use it only as a
    // cheap "something changed, rescan soon" signal — the actual scan
    // happens on the next GameTick, both on the client thread.
    @Subscribe
    public void onVarbitChanged(VarbitChanged event)
    {
        if (config.enabled())
        {
            questCheckPending = true;
        }
    }

    @Subscribe
    public void onGameTick(GameTick event)
    {
        if (!config.enabled() || !questCheckPending)
        {
            return;
        }
        questCheckPending = false;
        checkQuests();
    }

    // Scan every quest's state. On the first scan after login we just
    // record which quests are already FINISHED (the baseline) and send
    // nothing — that avoids replaying a player's whole quest log on every
    // login. After the baseline, any quest newly FINISHED is a real
    // in-session completion and gets sent.
    private void checkQuests()
    {
        if (!questBaselineDone)
        {
            for (Quest quest : Quest.values())
            {
                if (quest.getState(client) == QuestState.FINISHED)
                {
                    finishedQuests.add(quest);
                }
            }
            questBaselineDone = true;
            return;
        }

        for (Quest quest : Quest.values())
        {
            if (quest.getState(client) == QuestState.FINISHED && finishedQuests.add(quest))
            {
                // add() returned true → this quest wasn't finished before.
                sender.enqueue(DashEvent.quest(quest.getName()));
                log.debug("osrs-dash quest completed: {}", quest.getName());
            }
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
