# PvP decks: four attack cards per class (short design)

Status: approved by the user on 2026-11-22 ("this looks good"). It is built after the PvP Arena look (Stage 1) finishes.

## Why

The user: "we have some issues with pvp - some of the cards don't work. For example taunt doesn't work in pvp - we need
to make sure all classes have the same amount of attack cards … only in pvp".

**Today's 1v1 decks** (`ArenaHero.deck`, `shared/.../rules/Arena.kt`) give the classes different numbers of attack cards:

| Class | Attacks | Other cards |
|---|---|---|
| Mage | 6 | 0 |
| Rogue | 5 | 2 |
| Warrior | 3 | 3 |
| Cleric | 3 | 2 |

**Taunt only reflects in PvP.** With a single opponent there's no one to force to target you. All it does is reflect `reflectPct` (50 %) of the next hit back at the attacker, so it doesn't read as a taunt.

## Goals

- **Exactly 4 attack cards per class in PvP.**
- **PvP only.** Raid decks, the Raid rules and the Raid card texts stay unchanged.
- **Same on Android and iOS.** The deck lives in the shared rules (`ArenaHero.deck`), and Swift reaches it through the existing adapter.

## Decided (user-approved proposal)

| Class | PvP deck | Change |
|---|---|---|
| Warrior | Cleave, Shatter Strike, Flame Brand, **Shield Bash** · Shield Wall, Second Wind | Taunt replaced by new attack Shield Bash |
| Cleric | Smite, Radiant Mark, Holy Nova, **Judgment** · Heal (self), Divine Shield | Gains new attack Judgment |
| Rogue | Backstab, Poison Dagger, Exploit, Venom Cloud · Shadowstep, Bandage | Fan of Knives dropped |
| Mage | Firebolt, Frost Lance, Fireball, Siphon · **Mana Shield** | Blizzard and Arcane Spark dropped; gains new defence Mana Shield (blocks the next hit) |

**New cards.** All three are `arenaOnly`, get new wire ids and live in `balance/balance.json`:
- Shield Bash: cost 2, 10 physical.
- Judgment: cost 3, 14 holy.
- Mana Shield: self, blocks the next hit, like Shield Wall's `blockMs`.

These numbers are starting points, to be tuned with bot matches.

## Approaches

**Chosen: the PvP deck as data in the balance.** Each class gets a PvP deck list, the way `arenaCard` works today, so balance stays the one source. `ArenaHero.deck` reads the list.

**Rejected: filtering the Raid deck by rules in code.** It can't add cards, and it hides the deck from the balance file.

## Left to the builder

- **Card art:** 3 PixelLab generations. Show the user the prompts first (AGENTS.md).
- **Card text:** each new card has text on both platforms.
- **Tests:**
  - every class's PvP deck has exactly 4 attacks;
  - the Raid decks are unchanged.
- **Tuning:** check the numbers with bot-vs-bot Arena matches, and say in the report how close the win rates are between classes.
- **Docs:** update `docs/01-game-design.md` (Arena mode), guide 06, and the rune-raid-game-rules skill.
- **Hardware:** finish on physical devices with at least one Android-vs-iOS match.
