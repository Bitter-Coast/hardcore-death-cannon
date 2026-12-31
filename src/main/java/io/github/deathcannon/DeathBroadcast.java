package io.github.deathcannon;

import java.awt.image.BufferedImage;
import java.math.BigDecimal;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class DeathBroadcast
{
    private static final String PLAYER_AND_LEVEL =
        "([a-z0-9 _-]{1,12})\\s*\\(((?:\\d{1,4}|\\d,\\d{3})|\\d(?:\\.\\d{1,3})?k)\\)";
    private static final String HIT = "(?:a|an) ([\\d,]+) damage hit\\b(.*)";
    private static final Pattern LOCATION = Pattern.compile(
        " in (?:the )?([\\p{L}0-9 '\\-]{1,60})[.!]?", Pattern.CASE_INSENSITIVE);
    private static final Pattern NAMED_KILLER = Pattern.compile(
        "(.+?) killed " + PLAYER_AND_LEVEL + " with " + HIT, Pattern.CASE_INSENSITIVE);
    private static final Pattern UNNAMED_KILLER = Pattern.compile(
        PLAYER_AND_LEVEL + " was killed by " + HIT, Pattern.CASE_INSENSITIVE);
    private static final Pattern COLOR_CODES = Pattern.compile("@[a-z_]+@", Pattern.CASE_INSENSITIVE);
    private static final Pattern PREFIX = Pattern.compile("^\\[[^\\]]*\\]\\s*");
    private static final Pattern SPACES = Pattern.compile("\\s+");
    private static final Pattern TAGS = Pattern.compile("<[^>]*>");

    final String player;
    final String levelText;
    final int level;
    final String killer;
    final String damage;
    final String region;
    volatile BufferedImage emblem;
    boolean mapRequested;

    boolean isTopTen()
    {
        return rank >= 1 && rank <= 10;
    }

    boolean wilderness()
    {
        return "Wilderness".equalsIgnoreCase(region);
    }

    boolean explicitPlayerKill()
    {
        return "A player".equalsIgnoreCase(killer) || "Another player".equalsIgnoreCase(killer);
    }

    boolean prepared;
    int rank;
    volatile BufferedImage killerPortrait;
    BufferedImage scenePortrait;
    volatile BufferedImage npcPortrait;
    int npcId = -1;
    int sceneNpcId = -1;
    int npcAttempts;

    BufferedImage killerImage()
    {
        if (npcPortrait != null) { return npcPortrait; }
        if (scenePortrait != null) { return scenePortrait; }
        return killerPortrait != null ? killerPortrait : emblem;
    }

    volatile int hitAge = -1;
    volatile int lunge;
    volatile boolean attackPose;
    boolean deathPose;
    volatile BufferedImage rebuiltPortrait;
    Appearance appearance;
    int modelAttempts;
    final int starterStyle = java.util.concurrent.ThreadLocalRandom.current().nextInt(4);
    final boolean lastSeen;
    final boolean clanmate;
    final PlayerSighting sighting;
    TopSkill topSkill;

    private DeathBroadcast(String player, String levelText, int level, String killer, String damage, String region, PlayerSighting sighting, boolean lastSeen, boolean clanmate)
    {
        this.player = player;
        this.levelText = levelText;
        this.level = level;
        this.killer = killer;
        this.damage = damage;
        this.region = region;
        this.lastSeen = lastSeen;
        this.clanmate = clanmate;
        this.sighting = sighting;
    }

    DeathBroadcast withSighting(PlayerSighting sighting, boolean lastSeen)
    {
        return sighting == null ? this : new DeathBroadcast(player, levelText, level, killer, damage, region, sighting, lastSeen, clanmate);
    }

    DeathBroadcast withClanmate(boolean clanmate)
    {
        return clanmate ? new DeathBroadcast(player, levelText, level, killer, damage, region, sighting, lastSeen, true) : this;
    }

    static DeathBroadcast preview(String name, int level)
    {
        return new DeathBroadcast(name, Integer.toString(level), level, "Goblin", "12", null, null, false, false);
    }

    static DeathBroadcast parse(String message)
    {
        if (message == null || message.isEmpty()) { return null; }
        String plain = PREFIX.matcher(plainText(message)).replaceFirst("");
        Matcher match = NAMED_KILLER.matcher(plain);
        boolean named = match.matches();
        if (!named)
        {
            match = UNNAMED_KILLER.matcher(plain);
            if (!match.matches())
            {
                return null;
            }
        }

        int victim = named ? 2 : 1;
        String player = match.group(victim).trim();
        String display = match.group(victim + 1).toLowerCase(Locale.ROOT);
        String damage = match.group(victim + 2);
        Matcher location = LOCATION.matcher(match.group(victim + 3));
        String region = location.matches() ? location.group(1).trim() : null;
        String killer = named ? match.group(1).trim() : null;
        int level = display.endsWith("k")
            ? new BigDecimal(display.substring(0, display.length() - 1)).movePointRight(3).intValueExact()
            : Integer.parseInt(display.replace(",", ""));
        return player.isEmpty() || level <= 0 || level > 2376
            ? null : new DeathBroadcast(player, display, level, killer, damage, region, null, false, false);
    }

    static String plainText(String message)
    {
        String plain = TAGS.matcher(message.replace("<br>", " ")).replaceAll("").replace('\u00a0', ' ');
        return SPACES.matcher(COLOR_CODES.matcher(plain).replaceAll("").trim()).replaceAll(" ");
    }
}
