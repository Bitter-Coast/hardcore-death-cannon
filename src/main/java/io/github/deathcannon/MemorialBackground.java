package io.github.deathcannon;

public enum MemorialBackground
{
    IRON("Iron frame", -1, true),
    CLUE("01 Clue Scroll", 3395, false),
    QUEST("02 Quest Complete", 3032, false),
    ARRAV("03 Shield of Arrav", 25720, false),
    TAI_BWO("04 Tai Bwo Wannai", 8949, false),
    JOURNAL("05 Quest Journal", 49521, false),
    MAP("06 Treasure Map", 31920, false),
    REWARD("07 XP Reward", 15271, true),
    PATCHY("08 Patchy", 26445, false),
    LOVAKENGJ("09 Lovakengj", 36237, true),
    QUETZAL("10 Quetzal", 51193, true);

    private final String label;
    final int model;
    final boolean dark;

    MemorialBackground(String label, int model, boolean dark)
    {
        this.label = label;
        this.model = model;
        this.dark = dark;
    }

    @Override
    public String toString() { return label; }
}
