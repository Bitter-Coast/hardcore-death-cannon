package io.github.deathcannon;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.runelite.api.Client;

/** Only names from combat definitions can become Wiki queries. */
final class NpcNames
{
    private final Map<String, String> known = new HashMap<>();
    private final Map<String, Integer> fighters = new HashMap<>();
    private final List<DeathBroadcast> waiting = new ArrayList<>();
    private int[] ids;
    private int cursor;

    void request(DeathBroadcast death, WikiPortraits wiki)
    {
        if (death.killer == null || death.killer.length() > 80) { return; }
        String key = death.killer.toLowerCase(Locale.ROOT);
        String npc = known.get(key);
        if (npc != null && wiki != null) { wiki.request(npc, death); }
        death.npcId = fighters.getOrDefault(key, -1);
        if (death.npcId < 0 && (ids == null || cursor < ids.length) && waiting.size() < 100
            && !waiting.contains(death))
        {
            waiting.add(death);
        }
    }

    void clear()
    {
        waiting.clear();
    }

    boolean resolving(DeathBroadcast death)
    {
        return death.sceneNpcId < 0 && death.npcId < 0 && waiting.contains(death);
    }

    boolean likelyPlayerKill(DeathBroadcast death)
    {
        // A named Wilderness killer can be a player. Never infer this from a partial NPC scan.
        return death.explicitPlayerKill() || (death.wilderness() && death.killer != null
            && death.sceneNpcId < 0 && death.npcId < 0 && ids != null && cursor == ids.length
            && !known.containsKey(death.killer.toLowerCase(Locale.ROOT))
            && death.killer.matches("[a-zA-Z0-9 _-]{1,12}"));
    }

    boolean pending() { return !waiting.isEmpty(); }

    void tick(Client client, WikiPortraits wiki)
    {
        if (waiting.isEmpty()) { return; }
        if (ids == null)
        {
            var config = client.getIndexConfig();
            if (config == null) { return; }
            ids = config.getFileIds(9); // NPC definitions
            if (ids == null || ids.length == 0) { ids = null; return; }
        }
        // Incremental and on demand. Stop as soon as the requested names are resolved.
        long start = System.nanoTime();
        int limit = Math.min(ids.length, cursor + 1024);
        while (cursor < limit && !waiting.isEmpty() && System.nanoTime() - start < 800_000)
        {
            int id = ids[cursor++];
            var npc = client.getNpcDefinition(id);
            String name = npc == null ? null : npc.getName();
            if (name == null || "null".equals(name) || npc.getCombatLevel() <= 0) { continue; }
            String canonical = name.indexOf('<') < 0 ? name : DeathBroadcast.plainText(name);
            if (canonical.isBlank()) { continue; }
            String key = canonical.toLowerCase(Locale.ROOT);
            boolean first = known.putIfAbsent(key, canonical) == null;
            int[] models = npc.getModels();
            boolean drawable = models != null && models.length > 0 && fighters.putIfAbsent(key, id) == null;
            if (!first && !drawable) { continue; }
            waiting.removeIf(death -> {
                if (!canonical.equalsIgnoreCase(death.killer)) { return false; }
                if (first && wiki != null) { wiki.request(canonical, death); }
                if (drawable) { death.npcId = id; }
                return drawable;
            });
        }
        if (cursor >= ids.length) { waiting.clear(); }
    }
}
