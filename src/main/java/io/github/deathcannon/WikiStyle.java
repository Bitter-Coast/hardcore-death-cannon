package io.github.deathcannon;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Only the first recognised style in the monster infobox is a hint, never a sequence ID. */
enum WikiStyle
{
    MELEE, RANGED, MAGIC, UNKNOWN;

    private static final Pattern STYLE = Pattern.compile(
        "\\b(melee|stab|crush|slash|ranged|magic|magical|dragonfire|icy breath)\\b", Pattern.CASE_INSENSITIVE);

    static WikiStyle parse(String html)
    {
        int start = html.indexOf("infobox-monster");
        if (start < 0) { return UNKNOWN; }
        int end = html.indexOf("</table>", start);
        int label = html.indexOf("Attack style</a>", start);
        if (label < 0 || label >= end) { return UNKNOWN; }
        int cell = html.indexOf("<td", label);
        int close = html.indexOf("</td>", label);
        if (cell < 0 || close <= cell || close > end || close - cell > 4096) { return UNKNOWN; }
        String text = html.substring(cell, close).replaceAll("<[^>]*>", " ");
        Matcher style = STYLE.matcher(text);
        if (!style.find()) { return UNKNOWN; }
        switch (style.group().toLowerCase(Locale.ROOT))
        {
            case "stab": case "crush": case "slash": case "melee": return MELEE;
            case "ranged": return RANGED;
            default: return MAGIC;
        }
    }
}
