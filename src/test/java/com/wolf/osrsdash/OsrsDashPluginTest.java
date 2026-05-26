package com.wolf.osrsdash;

import net.runelite.client.RuneLite;
import net.runelite.client.externalplugins.ExternalPluginManager;

/*
 * Dev launcher. Runs the full RuneLite client with this plugin
 * side-loaded, so you can test it locally without publishing to the
 * Plugin Hub. Run this main() from IntelliJ, or via the shadowJar.
 *
 * This file lives in src/test so it never ships in the plugin jar.
 */
public class OsrsDashPluginTest
{
    public static void main(String[] args) throws Exception
    {
        ExternalPluginManager.loadBuiltin(OsrsDashPlugin.class);
        RuneLite.main(args);
    }
}
