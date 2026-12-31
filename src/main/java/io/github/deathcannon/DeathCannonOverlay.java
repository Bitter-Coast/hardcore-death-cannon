package io.github.deathcannon;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import javax.imageio.ImageIO;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.Skill;
import net.runelite.client.game.SpriteManager;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;

final class DeathCannonOverlay extends Overlay
{
    private static final int WIDTH = 320;
    private static final int HEIGHT = 204;
    private static final int BANNER_HEIGHT = 36;
    private static final int FOOTER = 48;
    private static final int COMPACT_SIZE = 128;
    private static final Color INK = new Color(35, 24, 13);
    private static final Color CLANMATE = new Color(21, 61, 106);
    private static final Color RED = new Color(135, 24, 9);
    private static final Color WHITE = new Color(255, 251, 239);
    private static final CacheFont FONT = new CacheFont("bold");
    private static final int CENTER = WIDTH / 2;
    private static final int ACTOR_OFFSET = 112;
    private static final int CAPTION_WIDTH = 264;
    private static final int EXTRA_LINE = 24;
    private static final double BODY = 1.25;
    private static final double TITLE = 1.5;
    private static final double NAME = BODY * (1 + Math.sqrt(5)) / 2;
    private static final DateTimeFormatter LAST_SEEN_DATE = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);
    private static final BufferedImage SCROLL = load("memorial-scroll.png");
    private static final BufferedImage RIBBON = goldRibbon();
    private static final BufferedImage SWORDS = crossedSwords();
    private static final int GRAVESTONE_SPRITE = 8920;
    private static final BufferedImage TOTAL = load("skills/overall.png");
    private static final Map<Skill, BufferedImage> ICONS = loadIcons();

    private final Client client;
    private final DeathCannonPlugin plugin;
    private final DeathCannonConfig config;
    @Inject private SpriteManager sprites;
    private volatile BufferedImage grave;
    private DeathBroadcast drawnDeath;
    private Caption caption;
    private BufferedImage drawnKiller;
    private BufferedImage drawnPlayer;
    private final MemorialFrame frame = new MemorialFrame();
    private int drawnSpriteCount;
    private int drawnHitAge;
    private int drawnLunge;
    private BufferedImage drawnGrave;
    private boolean drawnCompact;
    private int drawnWidth;
    private BufferedImage card;
    private volatile ScrollArt art;
    private ScrollArt drawnArt;

    private final RegionMap maps = new RegionMap();

    void prepareEmblem(DeathBroadcast death, boolean pk, java.util.concurrent.Executor executor)
    {
        if (death.emblem != null) { return; }
        if (pk || death.wilderness())
        {
            int id = pk ? net.runelite.api.SpriteID.FIGHT_PITS_WINNER_SKULL_RED : net.runelite.api.SpriteID.PLAYER_KILLER_SKULL;
            sprites.getSpriteAsync(id, 0, image -> death.emblem = image);
        }
        else
        {
            var center = WorldMapLabels.surface(death.region);
            if (center != null) { maps.request(client, executor, center, death); }
            else if (death.killer == null) { death.emblem = grave; }
        }
    }

    void prepareBackground()
    {
        MemorialBackground choice = config.background();
        if (choice == MemorialBackground.IRON || config.compactPopup())
        {
            art = null;
            return;
        }
        if (art != null && art.style == choice) { return; }
        try
        {
            art = ScrollArt.load(client, choice);
        }
        catch (RuntimeException unavailable)
        {
            art = null;
        }
    }

    @Inject
    DeathCannonOverlay(Client client, DeathCannonPlugin plugin, DeathCannonConfig config)
    {
        super(plugin);
        this.client = client;
        this.plugin = plugin;
        this.config = config;
        setPosition(OverlayPosition.TOP_CENTER);
        setLayer(OverlayLayer.ABOVE_WIDGETS);
        setMovable(true);
    }

    @Override
    public Dimension render(Graphics2D graphics)
    {
        DeathBroadcast death = plugin.active();
        long elapsed = plugin.elapsedMs();
        long duration = plugin.durationMs();
        BufferedImage gravestone = grave;
        boolean compact = death != null && config.compactPopup();
        if (death == null || elapsed >= duration || (compact && gravestone == null))
        {
            drawnDeath = null;
            caption = null;
            drawnKiller = null;
            drawnPlayer = null;
            card = null;
            return null;
        }

        int viewportWidth = client.getViewportWidth();
        int viewportHeight = client.getViewportHeight();
        ScrollArt paper = art;
        int baseWidth = compact ? COMPACT_SIZE : WIDTH;
        if (death != drawnDeath || caption == null) { caption = new Caption(death); }
        int baseHeight = compact ? COMPACT_SIZE : caption.height(paper);
        int requestedWidth = baseWidth * Math.max(50, Math.min(150, config.popupScale())) / 100;
        int width = Math.min(requestedWidth, Math.min(viewportWidth - 16, (viewportHeight - 20) * baseWidth / baseHeight));
        if (width >= (compact ? 48 : 160) && (compact || scaledHeight(width, baseHeight) <= viewportHeight - 20))
        {
            int x = width / 2;
            int y = 8;
            int height = compact ? width : scaledHeight(width, baseHeight);
            BufferedImage killer = death.killerImage();
            BufferedImage player = death.rebuiltPortrait;
            int spriteCount = frame.loadedCount();
            int hitAge = death.hitAge;
            int lunge = death.lunge;
            if (hitAge != drawnHitAge || lunge != drawnLunge || paper != drawnArt || player != drawnPlayer || spriteCount != drawnSpriteCount || killer != drawnKiller
                || drawnDeath != death || drawnCompact != compact || drawnWidth != width || drawnGrave != gravestone)
            {
                card = compact ? renderGravestone(death, width, gravestone) : renderCard(death, gravestone, width, frame, paper, caption);
                drawnHitAge = hitAge;
                drawnLunge = lunge;
                drawnArt = paper;
                drawnDeath = death;
                drawnKiller = killer;
                drawnPlayer = player;
                drawnSpriteCount = spriteCount;
                drawnGrave = gravestone;
                drawnCompact = compact;
                drawnWidth = width;
            }
            paint(graphics, card, elapsed, duration, x, y, width);
            return new Dimension(width, height + y);
        }
        return null;
    }

    void loadGravestone()
    {
        frame.load(sprites);
        sprites.getSpriteAsync(GRAVESTONE_SPRITE, 0, image -> grave = image);
    }

    static BufferedImage renderGravestone(DeathBroadcast death, int size, BufferedImage grave)
    {
        BufferedImage stone = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB_PRE);
        Graphics2D g = stone.createGraphics();
        try
        {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            g.drawImage(grave, 0, 0, size, size, null);
            // Use the cache sprite's blank stone strip as the face for the two inscription lines.
            g.drawImage(grave, at(size, 22), at(size, death.clanmate ? 50 : 58), at(size, 106), at(size, 108),
                11, 28, 53, 29, null);
            int textWidth = at(size, 78);
            int textScale = size >= 166 ? 2 : 1;
            FONT.draw(g, INK, death.player, size / 2, at(size, 79), textScale, textWidth, true);
            FONT.draw(g, INK, death.levelText, size / 2, at(size, 100), textScale, textWidth, true);
            if (death.clanmate)
            {
                FONT.draw(g, INK, "Clanmate", size / 2, at(size, 63), 1, textWidth, true);
            }
        }
        finally
        {
            g.dispose();
        }
        return stone;
    }

    private static int at(int size, int position)
    {
        return (int) Math.round((double) size * position / COMPACT_SIZE);
    }

    private static final class Caption
    {
        final String first;
        final String second;
        final int contentHeight;
        final String rankTitle;

        Caption(DeathBroadcast death)
        {
            rankTitle = death.rank >= 1 && death.rank <= 10 ? "Top 10  \u00b7  #" + death.rank + " Overall" : null;
            String damage = death.damage + " damage";
            String killer = death.killer == null ? death.region : DeathBroadcast.plainText(death.killer);
            String full = killer == null ? damage + " hit" : killer + " (" + damage + ")";
            boolean split = killer != null && FONT.width(full) * BODY > CAPTION_WIDTH;
            first = split ? killer : full;
            second = split ? damage : null;
            contentHeight = HEIGHT + (split ? EXTRA_LINE : 0) + (death.lastSeen && death.sighting != null ? FOOTER : 0);
        }

        int height(ScrollArt paper)
        {
            int sheet = paper == null ? contentHeight : paper.height(contentHeight);
            return rankTitle == null ? sheet : sheet + BANNER_HEIGHT;
        }
    }

    private static int scaledHeight(int width, int baseHeight)
    {
        // Preserve room for one-pixel font strokes even at the smallest scale.
        return (int) Math.round((double) Math.max(204, width) * baseHeight / WIDTH);
    }

    static BufferedImage renderCard(DeathBroadcast death, BufferedImage grave, int width, MemorialFrame frame)
    {
        return renderCard(death, grave, width, frame, null);
    }

    static BufferedImage renderCard(DeathBroadcast death, BufferedImage grave, int width, MemorialFrame frame, ScrollArt paper)
    {
        return renderCard(death, grave, width, frame, paper, new Caption(death));
    }

    private static BufferedImage renderCard(DeathBroadcast death, BufferedImage grave, int width, MemorialFrame frame,
        ScrollArt paper, Caption caption)
    {
        int baseHeight = caption.height(paper);
        int height = scaledHeight(width, baseHeight);
        BufferedImage card = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB_PRE);
        Graphics2D g = card.createGraphics();
        try
        {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            g.scale((double) width / WIDTH, (double) height / baseHeight);
            if (caption.rankTitle != null)
            {
                g.drawImage(RIBBON, 0, 0, null);
                FONT.draw(g, INK, caption.rankTitle, CENTER + 1, 24, TITLE, 242, true);
                FONT.draw(g, WHITE, caption.rankTitle, CENTER, 23, TITLE, 242, true);
                g.translate(0, BANNER_HEIGHT);
                baseHeight -= BANNER_HEIGHT;
            }
            boolean dark = paper == null ? frame.ready() : paper.style.dark;
            Color text = dark ? new Color(255, 220, 147) : INK;
            if (paper != null) { paper.draw(g, baseHeight); }
            else if (dark) { frame.draw(g, baseHeight); }
            else { g.drawImage(SCROLL, 0, 0, WIDTH, baseHeight, null); }
            if (paper != null)
            {
                paper.positionContent(g, baseHeight, caption.contentHeight);
            }
            drawHeading(g, death, grave, dark);
            drawScene(g, death);
            drawDetails(g, death, text);
            drawCaption(g, death, caption, text);
        }
        finally
        {
            g.dispose();
        }
        return card;
    }

    // Baked once at logical size. Mirror the notched ends around the centre of the card.
    private static BufferedImage goldRibbon()
    {
        BufferedImage ribbon = new BufferedImage(WIDTH, BANNER_HEIGHT, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = ribbon.createGraphics();
        try
        {
            for (int side = 0; side < 2; side++)
            {
                g.setColor(new Color(65, 40, 12));
                g.fillPolygon(new int[]{21, 28, 160, 160, 27, 21, 25},
                    new int[]{2, 0, 0, 33, 33, 31, 16}, 7);
                g.setColor(new Color(203, 157, 53));
                g.fillPolygon(new int[]{23, 29, 160, 160, 29, 23, 27},
                    new int[]{3, 1, 1, 31, 31, 30, 16}, 7);
                g.setColor(new Color(248, 204, 94));
                g.fillRect(29, 1, 131, 2);
                g.setColor(new Color(152, 103, 27));
                g.fillRect(29, 29, 131, 2);
                g.translate(WIDTH, 0);
                g.scale(-1, 1);
            }
        }
        finally
        {
            g.dispose();
        }
        return ribbon;
    }

    private static void drawHeading(Graphics2D g, DeathBroadcast death, BufferedImage grave, boolean dark)
    {
        if (grave != null)
        {
            drawContained(g, grave, CENTER - 16, 11, 32, 32);
        }
        if (death.clanmate)
        {
            FONT.draw(g, dark ? new Color(122, 215, 255) : CLANMATE, "Clanmate", CENTER, 60, BODY, 136, true);
        }
    }

    private static void drawScene(Graphics2D g, DeathBroadcast death)
    {
        int attacker = CENTER - ACTOR_OFFSET + death.lunge;
        BufferedImage killer = death.killerImage();
        if (killer != null && killer == death.emblem)
        {
            int size = killer.getWidth() == RegionMap.SIZE ? 60 : 46;
            drawContained(g, killer, CENTER - ACTOR_OFFSET - size / 2, 100 - size / 2, size, size);
        }
        else if (killer == null && death.killer != null)
        {
            drawContained(g, SWORDS, attacker - 22, 79, 44, 44);
        }
        else
        {
            drawActor(g, killer, attacker, death.attackPose);
        }
        BufferedImage player = death.rebuiltPortrait;
        if (player == null && death.sighting != null) { player = death.sighting.portrait; }
        drawActor(g, player, CENTER + ACTOR_OFFSET, death.deathPose);
        drawHit(g, death.damage, death.hitAge);
    }

    private static void drawDetails(Graphics2D g, DeathBroadcast death, Color text)
    {
        int nameWidth = 144;
        int baseline = death.clanmate ? 99 : 93;
        FONT.draw(g, INK, death.player, CENTER, baseline + 2, NAME, nameWidth, true);
        FONT.draw(g, WHITE, death.player, CENTER, baseline, NAME, nameWidth, true);
        drawStats(g, death, text);
    }

    private static void drawCaption(Graphics2D g, DeathBroadcast death, Caption caption, Color text)
    {
        divider(g, 154);
        FONT.draw(g, text, caption.first, CENTER, 179, BODY, CAPTION_WIDTH, true);
        int extra = 0;
        if (caption.second != null)
        {
            extra = EXTRA_LINE;
            FONT.draw(g, text, caption.second, CENTER, 179 + extra, BODY, CAPTION_WIDTH, true);
        }
        if (death.lastSeen && death.sighting != null)
        {
            divider(g, 192 + extra);
            PlayerSighting seen = death.sighting;
            String date = LAST_SEEN_DATE.format(seen.time.atZone(ZoneId.systemDefault()));
            FONT.draw(g, text, "Seen  \u00b7  " + date, CENTER, 214 + extra, BODY, CAPTION_WIDTH, true);
            FONT.draw(g, text, seen.displayLocation(), CENTER, 235 + extra, BODY, CAPTION_WIDTH, true);
        }
    }

    private static void divider(Graphics2D g, int y)
    {
        g.setColor(new Color(157, 125, 79));
        g.fillRect(32, y, 122, 1);
        g.fillRect(166, y, 122, 1);
        g.fillPolygon(new int[]{156, 160, 164, 160}, new int[]{y, y - 4, y, y + 4}, 4);
    }

    static void paint(Graphics2D graphics, BufferedImage card, long elapsed, long duration, int x, int y, int width)
    {
        Graphics2D g = (Graphics2D) graphics.create();
        try
        {
            float reveal = (float) Math.min(1, elapsed / 270.0);
            float fade = (float) Math.min(1, (duration - elapsed) / 450.0);
            g.setComposite(AlphaComposite.SrcOver.derive(reveal * fade));
            g.drawImage(card, x - width / 2, y - Math.round(7 * (1 - reveal)), null);
        }
        finally
        {
            g.dispose();
        }
    }

    private static void drawStats(Graphics2D g, DeathBroadcast death, Color text)
    {
        TopSkill top = death.topSkill;
        String skill = top == null ? "" : Integer.toString(top.level);
        int totalWidth = statWidth(g, death.levelText);
        int skillWidth = top == null ? 0 : 16 + statWidth(g, skill);
        int x = (WIDTH - totalWidth - skillWidth) / 2;
        drawStat(g, text, TOTAL, death.levelText, x);
        if (top != null)
        {
            drawStat(g, text, ICONS.get(top.skill), skill, x + totalWidth + 16);
        }
    }

    private static int statWidth(Graphics2D g, String value)
    {
        return 24 + FONT.drawWidth(g, value, BODY, 57);
    }

    private static void drawStat(Graphics2D g, Color text, BufferedImage icon, String value, int x)
    {
        drawContained(g, icon, x, 112, 20, 20);
        FONT.draw(g, text, value, x + 24, 129, BODY, 57, false);
    }

    private static final java.awt.Polygon HIT = new java.awt.Polygon(
        new int[]{-15, -9, -11, -5, -3, 1, 7, 7, 14, 10, 16, 10, 12, 5, 3, -1, -8, -7, -15, -10},
        new int[]{-5, -6, -12, -9, -15, -10, -14, -8, -9, -3, 2, 4, 11, 9, 15, 10, 14, 8, 7, 1}, 20);

    private static void drawHit(Graphics2D g, String value, int age)
    {
        if (age < 0 || age >= 640) { return; }
        Graphics2D p = (Graphics2D) g.create();
        try
        {
            p.translate(CENTER + ACTOR_OFFSET, 107 - age / 32);
            p.scale(1, g.getTransform().getScaleX() / g.getTransform().getScaleY());
            if (age < 80) { p.scale(1.13, 1.13); }
            if (age > 480) { p.setComposite(java.awt.AlphaComposite.SrcOver.derive((640 - age) / 160f)); }
            p.setColor(new Color(188, 12, 8));
            p.fill(HIT);
            p.setColor(new Color(86, 5, 1));
            p.draw(HIT);
            FONT.draw(p, Color.BLACK, value, 1, 6, BODY, 21, true);
            FONT.draw(p, Color.WHITE, value, 0, 5, BODY, 21, true);
        }
        finally
        {
            p.dispose();
        }
    }

    // A named attacker may have no local mesh or still be awaiting a Wiki portrait.
    private static BufferedImage crossedSwords()
    {
        BufferedImage icon = new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = icon.createGraphics();
        try
        {
            for (int i = 0; i < 2; i++)
            {
                g.setColor(INK);
                g.fillPolygon(new int[]{2, 8, 24, 19, 3}, new int[]{2, 3, 19, 24, 8}, 5);
                g.setColor(new Color(128, 141, 146));
                g.fillPolygon(new int[]{4, 7, 22, 19, 4}, new int[]{4, 4, 19, 22, 7}, 5);
                g.setColor(WHITE);
                g.fillPolygon(new int[]{4, 7, 22, 20}, new int[]{4, 4, 19, 20}, 4);
                g.setColor(INK);
                g.fillPolygon(new int[]{15, 24, 27, 24, 30, 26, 20, 18},
                    new int[]{24, 15, 18, 21, 27, 31, 25, 27}, 8);
                g.setColor(new Color(213, 147, 42));
                g.drawLine(17, 24, 24, 17);
                g.drawLine(18, 24, 25, 17);
                g.fillRect(25, 25, 3, 3);
                g.translate(32, 0);
                g.scale(-1, 1);
            }
        }
        finally
        {
            g.dispose();
        }
        return icon;
    }

    private static void drawActor(Graphics2D g, BufferedImage image, int center, boolean grounded)
    {
        if (image == null) { return; }
        BufferedImage mesh = grounded ? image : visibleBounds(image);
        double aspect = g.getTransform().getScaleY() / g.getTransform().getScaleX();
        double scale = Math.min(68.0 / mesh.getWidth(), 87.0 * aspect / mesh.getHeight());
        int w = Math.max(1, (int) Math.round(mesh.getWidth() * scale));
        int h = Math.max(1, (int) Math.round(mesh.getHeight() * scale / aspect));
        int floor = grounded ? 145 : 143 - Math.max(0, 68 - h) / 3;
        // Warm light behind the silhouette keeps dark armour and wings visible on the dialog.
        int middle = floor - h / 2;
        g.setPaint(new java.awt.RadialGradientPaint(center, middle, 46, new float[]{0f, 1f},
            new Color[]{new Color(255, 207, 123, 66), new Color(255, 192, 90, 0)}));
        g.fillRect(center - 44, middle - 46, 88, 92);
        int shadow = grounded ? 20 : Math.min(30, w / 2 + 3);
        g.setColor(new Color(0, 0, 0, 75));
        g.fillOval(center - shadow, floor - 4, shadow * 2, 8);
        g.fillOval(center - shadow * 2 / 3, floor - 2, shadow * 4 / 3, 5);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(mesh, center - w / 2, floor - h, w, h, null);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
    }

    // Fit the visible mesh, including long weapons, inside its own column. Called only on card rebuilds.
    private static BufferedImage visibleBounds(BufferedImage image)
    {
        int left = image.getWidth(), top = image.getHeight(), right = -1, bottom = -1;
        int opaque = 0;
        for (int y = 0; y < image.getHeight(); y++)
        {
            for (int x = 0; x < image.getWidth(); x++)
            {
                if ((image.getRGB(x, y) >>> 24) < 20) { continue; }
                // Some bosses have detached geometry far below the ground plane.
                if (y - bottom > image.getHeight() / 5 && opaque > 300)
                {
                    return image.getSubimage(left, top, right - left + 1, bottom - top + 1);
                }
                opaque++;
                left = Math.min(left, x);
                right = Math.max(right, x);
                top = Math.min(top, y);
                bottom = y;
            }
        }
        return right < 0 ? image : image.getSubimage(left, top, right - left + 1, bottom - top + 1);
    }

    static void drawContained(Graphics2D g, BufferedImage image, int x, int y, int width, int height)
    {
        double aspect = g.getTransform().getScaleY() / g.getTransform().getScaleX();
        double scale = Math.min((double) width / image.getWidth(), height * aspect / image.getHeight());
        int w = Math.max(1, (int) Math.round(image.getWidth() * scale));
        int h = Math.max(1, (int) Math.round(image.getHeight() * scale / aspect));
        g.drawImage(image, x + (width - w) / 2, y + (height - h) / 2, w, h, null);
    }

    private static Map<Skill, BufferedImage> loadIcons()
    {
        Map<Skill, BufferedImage> icons = new EnumMap<>(Skill.class);
        for (Skill skill : Skill.values())
        {
            icons.put(skill, load("skills/" + skill.name().toLowerCase(Locale.ROOT) + ".png"));
        }
        return icons;
    }

    static BufferedImage load(String name)
    {
        try (InputStream stream = DeathCannonOverlay.class.getResourceAsStream(name))
        {
            if (stream == null)
            {
                throw new IllegalStateException("Missing memorial cache export: " + name);
            }
            return ImageIO.read(stream);
        }
        catch (IOException ex)
        {
            throw new IllegalStateException("Could not load memorial cache export: " + name, ex);
        }
    }
}
