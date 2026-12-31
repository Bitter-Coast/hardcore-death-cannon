package io.github.deathcannon;

import net.runelite.api.Client;
import net.runelite.api.Skill;

final class TopSkill
{
    final Skill skill;
    final int level;
    private final long experience;

    TopSkill(Skill skill, int level, long experience)
    {
        this.skill = skill;
        this.level = level;
        this.experience = experience;
    }

    static TopSkill fromLocalPlayer(Client client)
    {
        TopSkill best = null;
        for (Skill skill : Skill.values())
        {
            best = choose(best, skill, client.getRealSkillLevel(skill), client.getSkillExperience(skill));
        }
        return best;
    }

    private static TopSkill choose(TopSkill best, Skill skill, int level, long experience)
    {
        return level > 0 && (best == null || level > best.level
            || (level == best.level && experience > best.experience)) ? new TopSkill(skill, level, experience) : best;
    }
}
