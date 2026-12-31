package io.github.deathcannon;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Client-thread routing: global broadcasts take priority over clan system messages. */
final class DeathBroadcastRouter
{
    static final long FALLBACK_MS = 2500;
    private final Map<String, Long> delivered = new LinkedHashMap<>();
    private final Map<String, Candidate> waiting = new LinkedHashMap<>();

    boolean offer(DeathBroadcast death, boolean clan, long now)
    {
        delivered.entrySet().removeIf(e -> now - e.getValue() >= 600_000);
        String key = death.player.replace('_', ' ').toLowerCase(Locale.ROOT);
        if (delivered.containsKey(key)) { return false; }
        if (clan)
        {
            waiting.putIfAbsent(key, new Candidate(death, now + FALLBACK_MS));
            if (waiting.size() > 256) { waiting.remove(waiting.keySet().iterator().next()); }
            return false;
        }
        waiting.remove(key);
        mark(key, now);
        return true;
    }

    List<DeathBroadcast> drain(long now)
    {
        if (waiting.isEmpty() || waiting.values().iterator().next().due > now) { return List.of(); }
        List<DeathBroadcast> ready = new ArrayList<>();
        Iterator<Map.Entry<String, Candidate>> entries = waiting.entrySet().iterator();
        while (entries.hasNext())
        {
            Map.Entry<String, Candidate> entry = entries.next();
            if (now >= entry.getValue().due)
            {
                ready.add(entry.getValue().death);
                mark(entry.getKey(), now);
                entries.remove();
            }
        }
        return ready;
    }

    private void mark(String key, long now)
    {
        delivered.put(key, now);
        if (delivered.size() > 2048) { delivered.remove(delivered.keySet().iterator().next()); }
    }

    void clear() { waiting.clear(); delivered.clear(); }

    private static final class Candidate
    {
        final DeathBroadcast death;
        final long due;
        Candidate(DeathBroadcast death, long due) { this.death = death; this.due = due; }
    }
}
