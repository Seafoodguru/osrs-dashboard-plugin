package com.wolf.osrsdash;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/*
 * Parses boss kill counts from game chat.
 *
 * Why chat parsing instead of ActorDeath? ActorDeath fires for ANY
 * actor death near you, and several major bosses (Zulrah, Vorkath,
 * raids) don't fire it cleanly for the boss itself. The reliable
 * signal every kill-count plugin uses is the game message the server
 * prints after a kill, e.g.:
 *
 *   "Your Vorkath kill count is: 1,234."
 *   "Your Zulrah kill count is: 57."
 *   "Your King Black Dragon kill count is: 8."
 *
 * Raids and a few bosses use slightly different wording (handled by
 * the second pattern). Anything unmatched is simply ignored.
 */
public final class KillCountParser
{
    // "Your <boss> kill count is: <number>."
    private static final Pattern KC = Pattern.compile(
        "Your (?<boss>.+?) (?:kill|completion) count is: (?<kc>[\\d,]+)"
    );

    // Raids: "Your completed Chambers of Xeric count is: 12."
    private static final Pattern RAID_KC = Pattern.compile(
        "Your completed (?<boss>.+?) count is: (?<kc>[\\d,]+)"
    );

    private KillCountParser()
    {
    }

    /** Result of a successful parse: which boss, and the new KC. */
    public static final class Result
    {
        public final String boss;
        public final int kc;

        Result(String boss, int kc)
        {
            this.boss = boss;
            this.kc = kc;
        }
    }

    /**
     * Try to extract a boss kill count from a chat line.
     * Returns null if the line is not a kill-count message.
     */
    public static Result parse(String message)
    {
        if (message == null || message.isEmpty())
        {
            return null;
        }

        Matcher m = RAID_KC.matcher(message);
        if (m.find())
        {
            return build(m.group("boss"), m.group("kc"));
        }

        m = KC.matcher(message);
        if (m.find())
        {
            return build(m.group("boss"), m.group("kc"));
        }

        return null;
    }

    private static Result build(String boss, String kcRaw)
    {
        try
        {
            int kc = Integer.parseInt(kcRaw.replace(",", ""));
            return new Result(boss.trim(), kc);
        }
        catch (NumberFormatException e)
        {
            return null;
        }
    }
}
