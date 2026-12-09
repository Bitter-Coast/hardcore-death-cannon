package se.sandr.killcam;

import java.io.IOException;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import net.runelite.client.util.Filepath;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Removes automatically saved replay files created by current development and older builds. */
final class ReplayFiles {
  private static final Logger LOG = LoggerFactory.getLogger(ReplayFiles.class);
  private static final Pattern GENERATED = Pattern.compile(
      "[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}\\.hcw");

  static void prune(KillCamRuntime.PluginDirectory directory, long now) {
    try {
      Filepath events = directory.get().joinSegment("events");
      if (!events.isDirectory()) return;
      try (Stream<Filepath> files = events.walk(1)) {
        files.filter(path -> GENERATED.matcher(path.getFileName()).matches()).filter(Filepath::isFile)
            .forEach(file -> {
              try {
                if (expired(file, now)) file.deleteIfExists();
              } catch (IOException e) {
                LOG.debug("Could not remove expired HCW replay", e);
              }
            });
      }
    } catch (IOException | java.io.UncheckedIOException e) {
      LOG.debug("Could not clean the HCW replay directory", e);
    }
  }

  static boolean expired(Filepath file, long now) throws IOException {
    return file.getLastModifiedTime().toMillis() <= now - RecentDeaths.RETENTION_MS;
  }

}
