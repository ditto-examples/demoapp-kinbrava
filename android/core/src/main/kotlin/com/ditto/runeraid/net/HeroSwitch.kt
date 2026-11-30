package com.ditto.runeraid.net

/**
 * The `--es hero Name` test switch (with `--es classId`): which saved hero it selects, or that it makes a new one.
 * Swift twin: `HeroSwitch` (RRFormat, for `RR_HERO` / `RR_CLASS`), same rule and test vectors.
 *
 * The rule (docs/guide/02): a hero with that name, and with that class when a class is given, is selected. With no
 * match a new hero is made with that name and the class (warrior when none is given). An existing hero is never
 * edited: a hero of the same name but another class stays as it is, and the switch makes a second one of the class
 * asked for (so a test always gets the class it asked for).
 *
 * Switches are never saved (AGENTS.md): selecting a saved hero is for this launch only, and the saved selection stays
 * as it was. A hero the switch creates is saved, with its selection, as before ([Applied.save]).
 */
object HeroSwitch {
    sealed interface Choice {
        /** Select this saved hero. */
        data class Select(val id: String) : Choice
        /** Make a new hero with this name and class (and select it). */
        data class Create(val name: String, val classId: String) : Choice
    }

    /** The class a new hero gets when the switch names none. */
    const val DEFAULT_CLASS = "warrior"

    /** The roster after the switch: its heroes, the selection for this launch, and whether to save both. */
    data class Applied(val characters: List<HeroCharacter>, val selectedId: String, val save: Boolean)

    /** [choose] applied to a roster; [newHero] makes the created hero (its id and portrait). null when the switch is off. */
    fun apply(heroes: List<HeroCharacter>, name: String?, classId: String?, newHero: (name: String, classId: String) -> HeroCharacter): Applied? =
        when (val c = choose(heroes, name, classId)) {
            is Choice.Select -> Applied(heroes, c.id, save = false)
            is Choice.Create -> newHero(c.name, c.classId).let { Applied(heroes + it, it.id, save = true) }
            null -> null
        }

    /** null when the switch is off (no name). */
    fun choose(heroes: List<HeroCharacter>, name: String?, classId: String?): Choice? {
        if (name.isNullOrEmpty()) return null
        val wanted = classId?.takeIf { it.isNotEmpty() }
        heroes.firstOrNull { it.name == name && (wanted == null || it.classId == wanted) }?.let { return Choice.Select(it.id) }
        return Choice.Create(name, wanted ?: DEFAULT_CLASS)
    }
}
