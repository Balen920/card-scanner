package cardscanner.core

/** Text as it sits on real cards; y runs from 0 at the top edge of the card to 1 at the bottom. */
object CardText {
    fun line(text: String, y: Float, x: Float = 0.06f, height: Float = 0.03f) =
        OcrLine(text, x, y - height / 2, minOf(1f, x + text.length * 0.02f), y + height / 2)

    /** The frame used since 2023: rarity and four digits, then set code and language. */
    fun magic2024(name: String, number: String, set: String, rarity: String = "R", rules: List<String> = RULES) = listOf(
        line(name, 0.055f, height = 0.04f), line("2 B", 0.055f, x = 0.85f),
        line("Sorcery", 0.585f), *rules.mapIndexed { i, text -> line(text, 0.66f + i * 0.04f) }.toTypedArray(),
        line("$rarity $number", 0.935f, height = 0.015f), line("$set • EN  MIRANDA MEEKS", 0.955f, height = 0.015f),
        line("™ & © 2024 Wizards of the Coast", 0.95f, x = 0.55f, height = 0.015f),
    )

    /** 2014 to 2023: number out of total, then set code and language. */
    fun magic2016(name: String, number: String, set: String, power: String = "3/3") = listOf(
        line(name, 0.055f, height = 0.04f), line("2", 0.055f, x = 0.88f),
        line("Artifact — Vehicle", 0.585f), line("Flying, haste", 0.68f), line("Crew 1", 0.76f),
        line(power, 0.91f, x = 0.85f),
        line("$number R", 0.935f, height = 0.015f), line("$set • EN SCOTT MURPHY", 0.955f, height = 0.015f),
        line("™ & © 2016 Wizards of the Coast", 0.95f, x = 0.55f, height = 0.015f),
    )

    /** 1998 to 2014: the number sits at the end of the copyright line, with no set code. */
    fun magic2009(name: String, number: String, years: String = "1993-2009") = listOf(
        line("$name R", 0.055f, height = 0.04f), line("Instant", 0.585f), line("$name deals 3 damage to", 0.68f),
        line("any target.", 0.72f), line("Christopher Moeller", 0.935f, height = 0.015f),
        line("™ & © $years Wizards of the Coast LLC $number", 0.955f, height = 0.015f),
    )

    /** Before 1998: no number at all. */
    fun magicOld(name: String, copyright: String? = null) = listOfNotNull(
        line(name, 0.06f, height = 0.04f), line("Instant", 0.56f), line("$name does 3 damage to one", 0.66f),
        line("target.", 0.70f), line("Illus. © Christopher Rush", 0.94f, height = 0.02f),
        copyright?.let { line(it, 0.96f, height = 0.012f) },
    )

    fun pokemon(name: String, bottom: String, hp: String = "60", copyright: String = "©2023 Pokémon / Nintendo / Creatures / GAME FREAK") = listOf(
        line("BASIC", 0.035f, height = 0.015f), line(name, 0.05f, x = 0.2f, height = 0.04f), line("HP $hp", 0.05f, x = 0.75f),
        line("NO. 0025  Mouse Pokémon  HT: 1'04\"  WT: 13.2 lbs.", 0.53f, height = 0.012f),
        line("Pika Punch", 0.62f, x = 0.3f), line("20", 0.62f, x = 0.85f),
        line("weakness", 0.88f, height = 0.012f), line("resistance", 0.88f, x = 0.4f, height = 0.012f), line("retreat", 0.88f, x = 0.7f, height = 0.012f),
        line("Illus. Ken Sugimori", 0.93f, height = 0.012f), line(bottom, 0.955f, height = 0.015f),
        line(copyright, 0.975f, x = 0.3f, height = 0.01f),
    )

    fun lorcana(name: String, version: String?, bottom: String) = listOfNotNull(
        line("4", 0.06f), line(name, 0.585f, height = 0.045f), version?.let { line(it, 0.625f, height = 0.025f) },
        line("Storyborn • Hero • Queen • Sorcerer", 0.665f, height = 0.018f),
        line("Freeze ⟳ — Exert chosen opposing character.", 0.73f, height = 0.02f),
        line("Matthew Robert Davies", 0.94f, height = 0.015f), line(bottom, 0.955f, height = 0.015f),
        line("©Disney", 0.955f, x = 0.8f, height = 0.015f),
    )

    val RULES = listOf(
        "Destroy target creature. If a creature card", "is put into a graveyard this way, return it",
        "to the battlefield under your control.",
    )
}
