"""Regenerate local sequence metadata from the project's RuneLite API jar.

Usage: python tools/attack_pairs.py path/to/runelite-api.jar
"""
import re
import subprocess
import sys
from pathlib import Path

output = subprocess.check_output(
    ["javap", "-constants", "-classpath", sys.argv[1], "net.runelite.api.gameval.AnimationID"],
    text=True,
)
ids = {key: int(value) for key, value in re.findall(r"int (\w+) = (\d+);", output)}
pairs = {}
for name, idle in ids.items():
    if not re.search(r"(^|_)(READY|IDLE)(?=\d*(_|$))", name):
        continue
    for action in ("ATTACK", "ATTACK_MELEE", "MELEE"):
        attack = re.sub(r"(^|_)(READY|IDLE)(?=\d*(_|$))", rf"\1{action}", name)
        if attack in ids:
            pairs[idle] = ids[attack]
            break

# These names match across unrelated rigs. Wyrm's walking model also differs from its combat rig.
for idle in (3211, 9379):
    pairs.pop(idle, None)

# Representative attacks for shared rigs where the broadcast cannot identify the weapon.
pairs[ids["HUMAN_READY"]] = ids["HUMAN_UNARMEDPUNCH"]
pairs[ids["HUMAN_STAFFREADY"]] = ids["HUMAN_STAFF_POUND"]
pairs[ids["XBOWS_HUMAN_READY"]] = ids["XBOWS_HUMAN_FIRE_AND_RELOAD"]
pairs[ids["BARROW_DHAROK_READY"]] = ids["BARROW_DHAROK_SLASH"]
pairs[ids["DH_SWORD_UPDATE_READY"]] = ids["DH_SWORD_UPDATE_SLASH"]
pairs[ids["GNOME_READY"]] = ids["GNOME_UNARMED_ATTACK"]
pairs[ids["M_MONKEY_READY"]] = ids["M_MONKEY_ATTACK_SCIMITAR"]
pairs[ids["ROOSTERREADY"]] = ids["ROOSTERATTACK"]

# Families that give the attack a weapon or style suffix.
pairs.update({
    311: 310, 2162: 59, 5070: 5069, 5483: 5485, 5484: 5486,
    5852: 5849, 6181: 6185, 6200: 6199, 6252: 6254,
})
# Other compatible poses with nonstandard action names.
pairs.update({
    1539: 1540, 1799: 1802, 2061: 2062, 3504: 3508, 4318: 4320,
    4527: 5369, 4702: 4701, 4703: 4701, 4706: 4685, 5225: 5228,
    5623: 5624, 5785: 5782, 5893: 5894, 6006: 6007, 6040: 6001,
    6219: 6226, 7650: 7658, 7829: 359, 8060: 8059, 8090: 8091, 8107: 8109,
    8222: 8224, 9594: 9594,
})

# Reviewed against the cache. Use actual attack poses rather than single-frame placeholders.
for idle in (8655, 8656, 8672):
    pairs.pop(idle, None)
pairs.update({
    622: 422,  # HUMAN_FISHING_CASTING -> HUMAN_UNARMEDPUNCH
    809: 390,  # HUMAN_DS_READY -> HUMAN_SWORD_SLASH
    842: 391,  # HUMAN_TRANSREADY -> HUMAN_SWORD_TRANSSLASH
    900: 99,  # DWARF_DRUNKREADY -> DWARF_ATTACK
    1270: 1273,  # LEECHREADY -> LEECHATTACK
    1275: 422,  # GHOUL_READY -> HUMAN_UNARMEDPUNCH
    1344: 1341,  # HORROR_DAGANNOTH_EMERGE_A -> HORROR_DAGANNOTH_ATTACK
    1480: 284,  # TROLLROMANCE_EAT -> TROLL_ATTACK
    2099: 359,  # OGRE_DANCE -> OGRE_ATTACK
    2400: 711,  # TBW_CLEANUP_TRIBESMEN_SURPRISE -> HUMAN_CASTSTRIKE
    2561: 7045,  # HUMAN_DH_WEAPON_READY -> DH_SWORD_UPDATE_SLASH
    2702: 422,  # PRISONER_READY_CRYING -> HUMAN_UNARMEDPUNCH
    2770: 422,  # DRUNK_PLAYER_READY -> HUMAN_UNARMEDPUNCH
    2945: 2951,  # EARTHWARRIOR_READY -> EARTHWARRIOR_CHOP
    2958: 2959,  # CHAMPIONS_HOBGOBLIN_READY -> CHAMPIONS_HOBGOBLIN_RANGE
    3328: 3326,  # ZYGOMITE_WIGGLE -> ZYGOMITE_ATTACK
    3460: 1025,  # _100_JUBBLY_OGRE_BOW -> OGRE_LONGBOW
    3815: 3816,  # CONFREADY -> CONFATTACK
    3822: 3823,  # LESSREADY -> LESSATTACK
    3828: 3829,  # NECKREADY -> NECKATTACK
    3846: 3353,  # BOOK_CHUCK_READY -> BOOK_CHUCK
    4193: 422,  # DTTD_CARRYING_CRATE_READY -> HUMAN_UNARMEDPUNCH
    4208: 422,  # DTTD_HAM_MEETING_READY -> HUMAN_UNARMEDPUNCH
    4311: 7026,  # FAIRY2_CENTAUR_READY -> GODWARS_CENTAUR_ATTACK_RANGED
    4402: 422,  # LUNAR_HAND_HIT -> HUMAN_UNARMEDPUNCH
    4424: 711,  # HUMAN_MOONCLAN_READY -> HUMAN_CASTSTRIKE
    4504: 711,  # HUMAN_NIGHTMARE_STAFF_READY -> HUMAN_CASTSTRIKE
    4539: 3467,  # DUCK_REWORK_LAND_READY -> SEAGULL_ATTACK
    4619: 64,  # QIP_DS_DELRITH_WEAKENED_PORTAL -> DEMON_ATTACK
    4675: 4679,  # DEMON_UPDATE_READY -> DEMON_UPDATE_ATTACK_GREATER
    4709: 422,  # MYQ3_MINING_WALL -> HUMAN_UNARMEDPUNCH
    5573: 5581,  # ZOMBIE_UPDATE_READY_ARM_CHAMPION -> ZOMBIE_UPDATE_ATTACK_CHAMPION
    5720: 4925,  # PENG_POLAR_BEAR_READY -> BEAR_REWORK_ATTACK
    5965: 5970,  # RAMBLE_ZOMBIE_EMERGE_HEAD -> RAMBLE_ZOMBIE_ATTACK
    6113: 390,  # OLAF2_UNDEAD_READY -> HUMAN_SWORD_SLASH
    6139: 6134,  # SURFACE_GOBLIN_UPDATE_BANNER_READY -> GOBLIN_UPDATE_CHAMPION_CASTING
    6328: 6329,  # DREAM_UNTOUCHABLE_READY_WALK -> DREAM_UNTOUCHABLE_ATTACK
    6764: 6761,  # CHOMPY_UPDATE_READY_AND_EXTRA -> CHOMPY_UPDATE_ATTACK
    6772: 6775,  # BIRD_FLYING_UPDATE_READY_AND_EXTRA_TOUCAN_AND_CORMARANT -> BIRD_FLYING_UPDATE_ATTACK
    6803: 6800,  # JUBBLY_UPDATE_READY_AND_EXTRA -> JUBBLY_UPDATE_ATTACK
    6815: 3467,  # DUCK_REWORK_LAND_READY_AND_EXTRA -> SEAGULL_ATTACK
    6818: 3467,  # DUCK_REWORK_UNDERWATER_READY_AND_EXTRA -> SEAGULL_ATTACK
    6828: 6184,  # QIP_OBSERVATORY_GOBLIN_SLEEPING -> SLICE_SURFACE_GOBLIN_SQUAT_UNARMED_ATTACK
    6927: 390,  # KR_KEEP_LE_FAYE_GUARD_READY -> HUMAN_SWORD_SLASH
    7002: 7008,  # SUPERIOR_HYDRA_IDLE -> SUPERIOR_HYDRA_ATTACK_RANGED
    7768: 7770,  # GG_DAWN_FLY -> GG_DAWN_ATTACK_RANGED
    7779: 7786,  # GG_DUSK_IDLE -> GG_DUSK_ATTACK_SLASH
    7781: 7785,  # GG_DUSK_IDLE_DEFENSIVE -> GG_DUSK_ATTACK_SLASH_DEFENSIVE
    7851: 7853,  # WILD_ZEALOT_IDLE -> WILD_ZEALOT_SLASH
    8031: 8039,  # MYQ4_VAMPIRE_READY -> MYQ4_VAMPIRE_GROUNDED_ATTACK
    8156: 8158,  # MY2ARM_TROLL_IDLE_KNUCKLEDRAG -> MY2ARM_TROLL_ATTACK_MELEE
    8701: 8705,  # VYRELADY_READY -> VYRELORD_CLAW
    8726: 8716,  # VYRELORD_DRAKAN_READY -> VYRELORD_MAGIC
    8895: 8903,  # FSB_READY -> FSB_TORRENT_CAST
    9063: 9064,  # NPC_XAMPHUR_COMBAT_IDLE -> NPC_XAMPHUR_COMBAT_ATTACK_GRASP
    9665: 9659,  # NPC_WARDENS_DORMANT01 -> NPC_WARDENS_MELEE01
    9892: 9895,  # MAHJARRAT_IDLE04 -> MAHJARRAT_ATTACK_MAGIC04
    10120: 10123,  # MAHJARRAT_IDLE_05 -> MAHJARRAT_ATTACK_MAGIC_05
    10661: 10662,  # ANTI_SANTA_IDLE -> ANTISANTA_ATTACK
    10863: 10869,  # NPC_MANTICORE_01_IDLE -> NPC_MANTICORE_01_TRIPLE_THROW
    10874: 10882,  # NPC_COLOSSI_FINALBOSS_01_IDLE -> NPC_COLOSSI_FINALBOSS_01_MELEE_ATTACK
    10889: 10892,  # NPC_COLOSSI_JAVELIN_01_IDLE -> NPC_COLOSSI_JAVELIN_01_RANGE_ATTACK
    10902: 10903,  # NPC_COLOSSI_SHOCKWAVE_01_IDLE -> NPC_COLOSSI_SHOCKWAVE_01_CLAPATTACK
    11104: 13229,  # NPC_HARPY_EAGLE_FLYING_IDLE_01 -> NPC_ALBATROSS_FLYING_ATTACK_01
    12133: 12136,  # NPC_VOIDFLARE_IDLE -> NPC_VOIDFLARE_EXPLODE
    12372: 12375,  # NPC_CUSTODIAN_STALKER03_READY02 -> NPC_CUSTODIAN_STALKER03_ATTACK01
    12386: 12388,  # NPC_CUSTODIAN_STALKER05_READY03 -> NPC_CUSTODIAN_STALKER05_ATTACK01
    12405: 12406,  # DOM_IDLE -> DOM_STANDARD_RANGE_ATTACK
    12421: 12419,  # DOM_BURROW_IDLE -> DOM_BURROWED_EXPLOSION
    12490: 9097,  # NPC_BOAR_COMBAT_IDLE_SILENT -> NPC_BOAR_COMBAT_MELEE
    12547: 12551,  # GRYPHON_IDLE01 -> GRYPHON_MELEE_ATTACK01
    12548: 12552,  # GRYPHON_BOSS_IDLE01 -> GRYPHON_BOSS_MELEE_ATTACK01
    12592: 12596,  # TORTUGAN_READY_STAFF -> TORTUGAN_STAFF_STAB
    13476: 13477,  # TI_GIANT_WASP_READY_WALK -> TI_GIANT_WASP_ATTACK
    13486: 13482,  # TI_MANTIS_READY -> TI_MANTIS_SLASH_ATTACK
    13494: 13495,  # TI_ROOTS_GIANT_ANTS_READY -> TI_GIANT_ANTS_ATTACK
    13926: 13925,  # NPC_MAGGOT_KING_IDLE_01 -> MAGGOT_KING_MELEEATTACK
    13993: 422,  # HUMAN_DISTANT_IDLE -> HUMAN_UNARMEDPUNCH
    14014: 14018,  # NPC_WYRD01_READY01 -> NPC_WYRD01_PUNCH_RIGHT
    14041: 14046,  # NPC_VENATOR_IDLE01 -> NPC_VENATOR_MELEE_ATTACK01
    14089: 390,  # HUMAN_WEAPONS_ARANEI_MAGIC_MADE_SWORD_IDLE -> HUMAN_SWORD_SLASH
    14534: 422,  # HUMAN_SIT_RECOVERING -> HUMAN_UNARMEDPUNCH
    14540: 14542,  # NPC_BORK_IDLE01 -> NPC_BORK_GONG_MELEE01
    14553: 14554,  # NPC_SMORK_IDLE01 -> NPC_SMORK_CANNON_ATTACK01
    14581: 14597,  # NPC_DAGONHAI_IDLE_01 -> NPC_DAGONHAI_ATTACK_MAGIC_01
    14582: 14593,  # NPC_DAGONHAI_IDLE_02 -> NPC_DAGONHAI_ATTACK_RANGED_01
    14745: 14752,  # NPC_ARCHIVE_GUARDIAN_IDLE01 -> NPC_ARCHIVE_GUARDIAN_MELEE_ATTACK01
    14783: 14786,  # MOIA_IDLE01 -> MOIA_DAGGER_ATTACK01
    14804: 14808,  # NPC_OCELLUS_PHASE1_IDLE -> NPC_OCELLUS_PHASE1_RAILGUN
})

# Shared combat rigs and exact cache effects. For a swarm, travelling hazard,
# or add without an attack sequence, use its own motion as a representative pose.
pairs.update({
    4158: 4157,   # Warriors' Guild catapult fire
    7336: 7345,   # Olm acid
    7355: 7358,   # Olm earthshock
    7351: 7351,   # Right claw has only idle, spawn and death
    11685: 11685, # Hueycoatl body in motion
    14895: 14898, 14899: 14902, 14903: 14906,  # Voidflare detonations
    10: 10,       # Swimming shark
    1688: 1689,   # Dark energy core flip
    3108: 3108,   # Harpie swarm
    2799: 2800,   # Karamthulhu tentacles
    8080: 8081,   # Bloat walks
    8569: 8571,   # Sleepwalker absorption
    5182: 5184,   # Chinchompa approach
    8102: 8101, 8076: 8077, 8096: 8095,  # Theatre of Blood adds advancing
    1018: 1021,   # Plague frog hop
    6737: 6737, 1261: 1261, 10331: 10331,  # Whirlpool, mist, DT2 sea snake
})

# Choose a combat model only when the client confirms the alternate has the same name.
combat_forms = {
    1281: 5631,  # riyl shadow
    1283: 5632,  # asyn shadow
    3549: 3550,  # menaphite thug
    7849: 7882,  # dusk
    7850: 7852,  # dawn
    8610: 8611,  # wyrm
    8706: 8708,  # olbertus
    10398: 10399,  # shadow wyrm
    10953: 10954,  # xamphur
    12584: 12585,  # bloodthirsty shadow wyrm
    13031: 13032,  # wyrmling
}

# Missing idle definitions. Only infer a rig for a specific NPC and exact model list.
model_rigs = {
    "883.6809": 2091,  # bed movement
    "1923.2214": 6410, "1924.2214": 6471, "1925.2214": 6412, "1926.2214": 6471,
    "2494.10302": 4281, "2495.10302": 4281, "2496.10302": 4281, "2497.10302": 4281,
    "3853.214": 10948,  # flying macaw
    "5121.26050": 6509,  # visible Rupert
    "5946.6318": 10221,  # splash
    "6802.32308": 4399, "8479.32308.32310": 4399,  # hanging bags
    "7512.10633": 7835, "7709.32999": 7561,
    "9663.31004.31009.31008.39752.31006": 808,
    "15688.59436": 13612,  # wreckage object, never change the shared shark idle
    "16944.63048": 15273,  # sampled in the local cache ahead of the API constants
    "15350.10375.246.28515.326.26619.179.260.10124.317": 808,  # Locked
    "9665.39758.39741.39748.39753.39763.29616.39762.39764": 808,  # c0lect0r890
    "9664.28882.39766.39772.39773.28884.28883.28888": 808,  # weast side49
    "9662.7608.7610.7605.7609.7606.7607.37021": 842,  # c4ssi4n
    "9661.7615.7617.7612.7616.7613.7614.37021": 842,  # Jyn
    "9660.28882.28887.28886.28885.28883.28888.28884": 808,  # r2t2pnsh0Ty
    "9659.5585.9458.26632.11736.176.218.28493.490": 808,  # mad melvin96
    "1830.2848": 10,  # Shark
    "2449.15359.15360.15361.15355.15362": 4158,  # Buinn
    "13487.32530": 11006,  # Enraged Eclipse Moon
    "13486.32530": 11016,  # Enraged Blue Moon
    "13485.32530": 10999,  # Enraged Blood Moon
    "13013.52534.56306": 11016,  # Blue Moon
    "13012.52529.56306": 11006,  # Eclipse Moon
    "13011.52530.56306": 10999,  # Blood Moon
    "14017.32530": 11685,  # Hueycoatl body
    "7555.32709": 7355,  # Great Olm (Left claw)
    "7554.32709": 7336,  # Great Olm
    "7553.32709": 7351,  # Great Olm (Right claw)
    "3552.215.6087.28515.26632.28285.181.176": 808,  # villager
    "5043.218.313.164.179.268.185.518.486.3330": 808,  # suit of armour
    "6595.38043.38117.38092.38058.38070.38123.38297.38292": 813,  # prifddinas guard
    "6698.5212.5219.5209.5216": 808,  # ghost guard
    "14201.19982": 171,  # jim
}

# Per-rig allowlist (melee, ranged, magic). Wiki text never supplies a sequence ID.
variants = {
    925: (284, 1142, 0), 926: (284, 1142, 0), 927: (284, 1142, 0),
    1183: (1184, 1251, 0), 1678: (1683, 0, 1679), 2603: (2610, 2611, 2613),
    2631: (2628, 2633, 0), 2984: (2985, 2989, 2988), 4484: (4491, 4490, 4492),
    5021: (5024, 5025, 0), 5447: (5450, 5451, 0), 6218: (6223, 6231, 0),
    6239: (6241, 6240, 0), 6317: (6318, 6325, 0), 6496: (80, 0, 81),
    6952: (6956, 6955, 0), 6976: (6981, 6980, 0), 7230: (7226, 7227, 7225),
    7810: (7811, 7815, 0), 7902: (7900, 7914, 0),
    8233: (0, 8235, 8236), 8260: (0, 8261, 8262),
    8512: (8510, 0, 8511), 8526: (8528, 8530, 8529), 8553: (0, 8554, 8555),
    8562: (0, 8564, 8565), 8613: (8594, 8596, 8595), 8703: (8705, 0, 8716),
    9572: (0, 9575, 9577), 10174: (10176, 0, 10177),
}
choices = {}
for idle, attacks in variants.items():
    pairs[idle] = next(seq for seq in attacks if seq)
    for style, seq in zip(("MELEE", "RANGED", "MAGIC"), attacks):
        if seq and seq != pairs[idle]:
            choices[f"{idle}.{style}"] = seq
assert set(choices.values()) <= set(ids.values())
# Representative movements also include walking, opening, swinging and collapsing.
pairs.update({5563: 5549, 1639: 1640, 11722: 11720, 14999: 422, 13612: 13614})
for seq in (2091, 6410, 6471, 6412, 4281, 10948, 6509, 10221, 4399, 7835, 7561):
    pairs[seq] = seq
assert set(pairs.values()) <= set(ids.values())
pairs[15273] = 15273  # cache-only, checked against NPC and model above
path = Path(__file__).resolve().parents[1] / "src/main/resources/io/github/deathcannon/attacks.properties"
with path.open("w", encoding="ascii", newline="\n") as out:
    out.write("# Idle sequence = attack sequence. Generated by tools/attack_pairs.py\n")
    for idle, attack in sorted(pairs.items()):
        out.write(f"{idle}={attack}\n")
    for key, attack in sorted(choices.items()):
        out.write(f"{key}={attack}\n")
    for npc, variant in combat_forms.items():
        out.write(f"form.{npc}={variant}\n")
    for signature, idle in model_rigs.items():
        out.write(f"rig.{signature}={idle}\n")
print(f"{len(pairs)} animation pairs and {len(choices)} style alternatives")
