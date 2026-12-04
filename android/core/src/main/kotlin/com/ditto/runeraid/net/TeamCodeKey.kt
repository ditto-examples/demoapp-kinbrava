package com.ditto.runeraid.net

/**
 * The 2v2 TEAM CODE field's JOIN A TEAM guard, shared by the button and the keyboard's action key (Go, or Enter from a
 * keyboard that sends a key instead of the action): JOIN while the button would be enabled, otherwise the key only
 * closes the keyboard. The code itself is checked by the shared rule (`Registration.joinCheck`, "A team code is 4
 * letters."), so a short code reaches the same line from the key as from the button. Android only: the iOS field has
 * no action key wired.
 */
object TeamCodeKey {
    enum class Action { JOIN, CLOSE_KEYBOARD }

    /**
     * JOIN A TEAM is enabled: the rule lets this phone pick a team ([canPickTeam]), a hero is selected, no entry is being
     * written, and something is typed.
     */
    fun canJoin(canPickTeam: Boolean, hasHero: Boolean, writing: Boolean, typed: String): Boolean =
        canPickTeam && hasHero && !writing && typed.isNotEmpty()

    /** What the keyboard's action key does. */
    fun action(canPickTeam: Boolean, hasHero: Boolean, writing: Boolean, typed: String): Action =
        if (canJoin(canPickTeam, hasHero, writing, typed)) Action.JOIN else Action.CLOSE_KEYBOARD
}
