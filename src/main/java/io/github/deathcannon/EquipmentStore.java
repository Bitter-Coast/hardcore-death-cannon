package io.github.deathcannon;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import net.runelite.api.PlayerComposition;
import net.runelite.client.util.Filepath;

final class EquipmentStore
{
    static final int LIMIT = 100_000;
    private static final int LEGACY = 0x48434501;
    private static final int FORMAT = 0x48434502;
    private final Map<String, Appearance> changes = new LinkedHashMap<>();
    private Map<String, Appearance> stored = Map.of();

    synchronized Appearance get(String name)
    {
        Appearance pending = changes.get(name);
        return pending != null ? pending : stored.get(name);
    }

    synchronized void observe(String name, PlayerComposition composition)
    {
        if (name == null || name.isEmpty() || name.length() > 12
            || composition == null || composition.getTransformedNpcId() >= 0) { return; }
        Appearance next = Appearance.capture(composition);
        if (next == null) { return; }
        Appearance previous = get(name);
        if (previous != null && previous.matches(next) && next.seen - previous.seen < 60_000) { return; }
        changes.remove(name);
        changes.put(name, next);
        if (changes.size() > LIMIT) { changes.remove(changes.keySet().iterator().next()); }
    }

    synchronized boolean dirty()
    {
        return !changes.isEmpty();
    }

    private static Map<String, Appearance> load(Filepath file) throws IOException
    {
        if (!file.isFile()) { return new HashMap<>(); }
        try (InputStream input = file.openInputStream())
        {
            return read(input);
        }
    }

    void restore(Filepath directory) throws IOException
    {
        synchronized (EquipmentStore.class)
        {
            Map<String, Appearance> loaded = load(directory.join("equipment.gz"));
            synchronized (this) { stored = loaded; }
        }
    }

    // Only copy unsaved rows under the client lock. Merge and compress on the worker.
    void flush(Filepath directory) throws IOException
    {
        synchronized (EquipmentStore.class)
        {
            Map<String, Appearance> delta;
            synchronized (this)
            {
                if (!dirty()) { return; }
                delta = new HashMap<>(changes);
            }
            directory.createDirectories();
            Filepath file = directory.join("equipment.gz");
            try (FileChannel channel = directory.join("equipment.lock").openFileChannel(
                StandardOpenOption.CREATE, StandardOpenOption.WRITE); var lock = channel.lock())
            {
                Map<String, Appearance> merged = load(file);
                delta.forEach((key, outfit) -> merged.merge(key, outfit, (a, b) -> a.seen > b.seen ? a : b));
                if (merged.size() > LIMIT)
                {
                    var oldest = merged.entrySet().stream()
                        .sorted(Map.Entry.comparingByValue((a, b) -> Long.compare(a.seen, b.seen)))
                        .limit(merged.size() - LIMIT).map(Map.Entry::getKey).toArray(String[]::new);
                    for (String key : oldest) { merged.remove(key); }
                }
                Filepath tmp = directory.createTempFile("equipment-", ".tmp");
                try
                {
                    try (OutputStream stream = tmp.openOutputStream()) { write(merged, stream); }
                    try
                    {
                        tmp.moveTo(file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                    }
                    catch (AtomicMoveNotSupportedException ex)
                    {
                        tmp.moveTo(file, StandardCopyOption.REPLACE_EXISTING);
                    }
                }
                finally
                {
                    tmp.deleteIfExists();
                }
                synchronized (this)
                {
                    stored = merged;
                    delta.forEach((key, value) -> changes.remove(key, value));
                }
            }
        }
    }

    static void write(Map<String, Appearance> outfits, OutputStream stream) throws IOException
    {
        try (DataOutputStream out = new DataOutputStream(new java.io.BufferedOutputStream(new GZIPOutputStream(stream, 32768))))
        {
            out.writeInt(FORMAT);
            out.writeInt(outfits.size());
            for (var entry : outfits.entrySet())
            {
                out.writeUTF(entry.getKey());
                entry.getValue().write(out);
            }
        }
    }

    static Map<String, Appearance> read(InputStream stream) throws IOException
    {
        Map<String, Appearance> outfits = new HashMap<>();
        try (DataInputStream in = new DataInputStream(new java.io.BufferedInputStream(new GZIPInputStream(stream, 32768))))
        {
            int format = in.readInt();
            if (format != FORMAT && format != LEGACY) { throw new IOException("Unknown equipment format"); }
            int count = in.readInt();
            if (count < 0 || count > LIMIT) { throw new IOException("Invalid equipment count"); }
            for (int i = 0; i < count; i++)
            {
                String name = in.readUTF();
                if (name.length() > 12) { throw new IOException("Invalid equipment key"); }
                outfits.put(name, Appearance.read(in, format == LEGACY));
            }
            if (in.read() != -1) { throw new IOException("Unexpected equipment data"); }
        }
        return outfits;
    }
}
