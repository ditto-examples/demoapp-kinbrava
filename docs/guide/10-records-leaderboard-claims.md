# 10 — Run records, prize codes, leaderboard and claims

Spec: `docs/superpowers/specs/2026-11-20-settings-events-stats-design.md`. This page says what the code does today.

Every Raid run and every Arena match is saved as a record that syncs over the mesh. Each human player gets a secret prize code for it. The host can look a code up and mark it claimed. Phones and the host show a leaderboard built from the records. No names, emails or contact details are stored: a hero name is a game name, and a device code is the per-install code.

## Files

The rules are C++ (`cpp/rules/src/Records.cpp` for records and rankings, `cpp/claims/` for the code format and hash input). Each app reaches them through its own binding: Android through JNI from `android/core/src/main/kotlin/com/ditto/runeraid/stats/` (written `android/core/.../stats/` below), Apple through the SwiftPM targets `RRRules` and `RRClaims` in RRNet, MonoGame through the C ABI.

| What | Kotlin (`android/core/.../stats/`) | Swift (`apple/Packages/RRNet/Sources/`) |
| --- | --- | --- |
| Codes, check character, hash, typing | `ClaimCode.kt`, `NativeClaimCodes.kt`, `SecureRandom.android.kt` | `RRFormat/ClaimCode.swift`, `RRFormat/ClaimTyping.swift` (`Stats.ClaimCode`) |
| Record types and document shapes | `Records.kt`, `RecordDocs.kt` | `RRFormat/StatsRecords.swift` (`Stats.RunRecord` and friends) |
| Run record from a finished room | `RunRecords.kt` (`RunRecords.fromRoom`) | `RRNet/TableHost.swift`, via the host app's `RaidRules.runRecord` adapter |
| A phone's own codes | `LocalClaims.kt` | `RRFormat/DeviceSettings.swift` (`ClaimBook`) |
| Rankings, claim state, lookup, when a phone may show a code | `Leaderboard.kt`, `Claims.kt`, `PhoneCodes.kt`, `RecordRules.kt` (over `NativeRecords`) | `SharedStatsRules` in `RRNet/NativeStats.swift`, over `RRRules` |
| Sync (subscriptions, writes, mark claimed) | `android/net/.../StatsSync.kt` | `RRNet/StatsSync.swift` |
| Screen data | `android/core/.../net/StatsModels.kt` | `RRNet/StatsModel.swift` |
| Screens | Cocos `CocosPrizeHistory.kt`, `PlayerPage.cpp` | `RRNet/StatsViews.swift`, `RRNet/ClaimViews.swift` |

`Stats.` in Swift means the Swift twin of a Kotlin type with the same name. The prefix keeps the Swift names apart from the plain Kotlin ones.

## Claim codes

- **Format:** `RR-XXXX-XXXX-XXX`. That is 10 random characters plus 1 check character, grouped 4-4-3. The QR holds the same text.
- **Alphabet:** `23456789ABCDEFGHJKMNPQRSTUVWXYZ` (31 characters; no 0, O, 1, I or L). About 8 x 10^14 codes.
- **Check character:** with vᵢ the alphabet index of body character i (1 to 11), the weighted sum Σ i·vᵢ must be 0 mod 31. 31 is prime, so every single wrong character and every swap of two neighbours is caught.
- **Generating:** 24 secure random bytes, with rejection sampling (bytes of 248 or more are skipped), until there are 10 characters.
- **Typed input:** `ClaimCode.parse` upper-cases, drops spaces and the separators `- _ . ·` and the dash look-alikes, and drops a leading `RR`. What is left must be 11 alphabet characters that pass the check. Nothing is "fixed" (0 is not turned into O). `ClaimCode.typing` is what the CLAIM field uses; see below.
- **Only a hash is ever synced.** The hash is SHA-256 over `"runeraid-claim-v1:" + the 11 body characters`, then re-hashed 49,999 more times (50,000 rounds in all), written as lower-case hex. The salt is fixed, so a lookup is one direct hash. The rounds make it too slow to try every code. Kotlin and Swift use the same test vectors.
- **Cost:** about 15 to 30 ms on Apple, about 70 to 190 ms on Android phones (debug builds). So every hash runs off the main thread (see Phones below).

## Collections and documents

Three collections. Every document has a composite `_id`, `v: 1`, and times as epoch milliseconds from the writing device's clock. The same document shape is used on both platforms; a reader ignores unknown fields and treats a null or missing optional field as "none".

| Collection | Written by | `_id` | Body |
| --- | --- | --- | --- |
| `runs` | the host, when a run ends | `{hostCode, runId}` | `startedAtMs`, `endedAtMs`, `tableLabel`, `eventName?`, `difficulty` (`easy`, `normal`, `hard`, or `ditto_office`), `outcome` (`won`, `lost`, `ended`), `score`, `roomsCleared`, `hasBots`, `team` (sorted hero ids), `players` {heroId: {`seat`, `deviceCode`, `characterName`, `classId`, `portraitId`, `isBot`, `damage`, `healing`, `saves`, `codeHash?`}} |
| `arenaResults` | each phone, at the end of a match (both phones write) | `{matchId, heroId}` (the writer's hero) | `playedAtMs`, `eventName?`, `selfBot?` (this phone played by itself; absent in older builds), `deviceCode`, `characterName`, `classId`, `portraitId`, `opponent` {heroId, deviceCode, characterName, classId, portraitId}, `outcome` (`win`, `lose`, `draw`, the writer's side), `hpLeft`, `damageDealt`, `hasBots`, `codeHash?` |
| `claims` | any host, from MARK CLAIMED | `{codeHash, hostCode}` | `kind` (`run` or `arena`), `recordId` (the run id or match id), `claimedAtMs` |

Design points:
- **One document per run, per match and hero, or per code and host.** Nothing is shared and nothing is a counter, so offline writes merge safely.
- **`players` is a map keyed by hero id**, not an array (data-modeling skill). Seat order is in `seat`. `team` is an array because it has one writer. On read the team is always worked out again from `players`, so a bad stored `team` can't break the boards.
- **Every seat needs a unique, non-empty hero id.** `RunRecords.fromRoom` falls back to the player id for a missing or repeated one. Host bots get `bot-<hostDeviceCode>-<n>`.
- **A player is a hero:** the hero's local id (`HeroCharacter.id`) plus the device code. A rename or several heroes on one phone stay correct; the leaderboard shows the latest name.
- **The event is a label, not a partition.** Discovery (`_id.eventId = "dev"` on `tables` and `arenaMatches`) is unchanged. Records carry the event name. Phones copy it from the host they join; in the Arena each phone uses its own event setting.
- **Optional fields** (`eventName`, a bot's `codeHash`) are written as null in every write, so an update never keeps an older value (a map overwrite keeps keys that are left out). The compact form without nulls is only the test-vector form.
- **Which write mode.** `INSERT INTO <coll> DOCUMENTS (:doc) ON ID CONFLICT DO UPDATE` for final records (the host's finished run, every Arena record). `ON ID CONFLICT DO NOTHING` for the partial record the host writes when it leaves early (background or quit) with outcome `ended`, so a late partial write can never replace the final one; and for `claims`, so marking twice from one host is harmless. A run that finishes after an early save replaces the `ended` record under the same id.
- **Writes** run off the main thread, are retried 3 times, and are logged (`stats: wrote …`). They never block play. The iOS host's background save runs inside a background-task assertion with an expiration handler that ends it; `willTerminate` waits up to 1.5 s.

### Subscriptions

`StatsSync` (Swift and Kotlin) starts on every device (host, iOS phone, Android phone) and registers the same three whole-collection queries: `SELECT * FROM runs`, `SELECT * FROM arenaResults`, `SELECT * FROM claims`. The same shape on every peer lets any device relay any record. The event filter is a local filter on `eventName`, never a subscription. A local observer per collection parses the documents into the data the screens read, off the main thread (Swift: one private serial queue via `deliverOn:`, the shared rules parse each snapshot there through `StatsRules.prepare`, and one main-actor consumer applies the snapshots in order into `DittoStatus.statsData`; Kotlin: the handler starts on the main thread on Android, so it hops to `Dispatchers.Default` inside, and publishes a `StateFlow<StatsRecords>`) and logs `stats: <coll> N document(s), newest {…}`.

The documents are shaped to sync to the Big Peer unchanged when server mode works with Data Streams (SF-011). No server work has been done.

## What a run writes, step by step

1. **Hello** carries `hero_id`, `code_hash` and `bot_mode` (fields 5, 6, 7), and `PhaseChange` carries `run_id` (field 12). `ArenaHello` carries `hero_id` and `bot_mode` (fields 8, 9). They are appended fields: the protocol stays **6**. An old phone gets an empty hero id (the host keys the row by its player id) and no hash.
2. **Phone side.** `ClaimBook` makes a code before the run and keeps it, so a phone restarted mid-run keeps the hash the host already has. When the first room starts, the phone commits the code to the run id and saves the code with its row. At the results it adds the outcome, score and its own totals, and moves on to a fresh code. A code is never used for a second run: if a code is already committed to another run id, a fresh one is made and Hello is sent again. Leaving mid-run also rotates. Each Arena match gets its own code.
3. **Hash off the main thread.** Hello goes out without a hash until it is ready, and again when hashing finishes. The host keeps the latest non-empty hash; an empty one never clears it.
4. **Host side.** `startRoom` makes a lowercase UUID run id. `RunSeatState` (RRFormat) freezes each seat's hero id once the run starts and makes bot mode sticky for the run. At victory, defeat and End raid, `finish()` builds the record with `RunRecords.fromRoom` (outcome `won` or `lost` from the room, otherwise `ended`) and writes it. Damage, healing and saves come from `RaidRoom.runStats()`, which is still there after a loss.
5. **Phones show the code only when a record holds its hash** (`PhoneCodes.status`): the host's `runs` row, or this phone's own `arenaResults` record. Until then the card says "SAVING YOUR PRIZE CODE…".

## Bots

Any run or Arena match with a bot in it is left out of every leaderboard. The record is still saved, with `hasBots` set.
- **Run rows:** host bots and phones in bot mode are bot rows (`isBot`, no `codeHash`). `Hello.bot_mode` is sticky for the run: a phone that turns bot mode on at any point is a bot row. A bot never gets a card or a code.
- **Arena:** a match is a bot match if either side was on autoplay (`ArenaHello.bot_mode`). The bot's side has no code. A saved Raid bot mode does not flag an Arena match played as a human.
- **A human in a run with a bot** is registered (the code works and can be claimed) but not ranked. Lookups never return a bot row or the Arena record of a phone in bot mode, by code or by name. An Arena record says so itself: `selfBot` (optional; true when that phone played by itself, false for a human, written by both phones). A record without the field (older builds) falls back to `hasBots` and no code, which wrongly hides one case: a human's record of an unconfirmed result against a bot, from an older build. A hero's latest name never comes from a bot row either (`latestNames`); a human's Arena record against a bot names only the human.
- **MY CODES agrees with the board:** a phone's Arena code is "ranked" only when no record of that match has bots (`arenaMatchHasBots`, the rule `Leaderboard.build` uses).

### Removing bot-only records (host)

System Configuration → PRIZES → **REMOVE BOT-ONLY RECORDS** (host only; phones have no such row). The row shows what the rule finds ("5 raids and 2 Arena matches played only by bots", "No bot-only records" when there is nothing, "Not ready yet" until Ditto and the stats rules run). A tap re-runs the rule and asks "Remove bot-only records?" with the counts and the limits below; REMOVE deletes exactly the ids of the counts the dialog showed (a record that syncs in meanwhile is not removed unseen), CANCEL drops them. Afterwards the row says "Removed 5 raids and 2 Arena matches." (with "Some records could not be removed. Run it again." if a delete failed, and "about N" Arena matches only when Ditto removed Arena documents whose ids could not be read, `rawArenaResults != arenaResults.count`; unreadable raid ids alone do not make the Arena number "about").

- **What it removes** (`BotOnlyRules`, `android/core/.../stats/BotOnlyRecords.kt`, over the C++ record rules): a `runs` document where every player row is a bot (`isBot`); and the two `arenaResults` documents of an Arena match when both are present and both carry `selfBot == true`. One DQL `DELETE FROM <collection> WHERE _id IN :ids` per collection (the mesh-wide delete, not a local evict), in `StatsSync.removeRecords`, called only from the host's `BotRecordsCleanup`.
- **What it never removes:** a raid with any person in it; an Arena match with a human, with only one record synced so far, or from a build before `selfBot` existed (no explicit mark: it cannot be proven bot-only); any record that carries a prize code; `claims` documents (a bot has no code, so a bot-only record has no claim).
- **7-day limit:** devices that are offline get the removal when they next sync. A device that was offline for more than 7 days can bring a removed record back; run the action again.
- **Not live:** the count is computed when the sheet opens and again on a tap (the dialog shows that fresh one), not continuously. The last result is kept by the host, so reopening the sheet shows it and the row stays disabled while a removal is still running.
- **Lab switch:** `RR_REMOVE_BOT_RECORDS=list` logs what would be removed and removes nothing; `=1` removes once at launch without a dialog (guide 02; run `list` first).

## Rankings (`Leaderboard.kt`)

Rankings are rules, so they live in `cpp/rules/src/Records.cpp` only. Android calls them through `Leaderboard.kt` (JNI), Apple through `SharedStatsRules` (`RRNet/NativeStats.swift`).

- **Event filter:** an event name that is empty means all time. Otherwise the record's label must match, ignoring case and surrounding spaces. Under an event filter one phone's Arena record in that event is enough to credit both heroes.
- **Never ranked:** records with bots. Runs are de-duplicated by (hostCode, runId); Arena records by (matchId, hero). One bot record in a match excludes the whole match.
- **TOP TEAMS:** one board per difficulty (Easy, Normal, Hard), then DITTO OFFICE for hidden-level runs (record `difficulty` `ditto_office`; labels come from `RunLabel` in `android/core/.../stats`, Swift twin `Stats.RunLabel`: "DITTO OFFICE" in titles, "Ditto Office" in detail lines). A team is the set of heroes in a run (2 to 4, by hero id), so the same group playing again is the same team; there is no typed team name. Each team appears once with its best won run: higher score first, earlier end time breaks ties. It shows the heroes' latest names.
- **TOP DAMAGE and TOP HEALING:** each hero (hero id plus device code) appears once with their best single run, any outcome. Ties go to the earlier run. A value of 0 is left off.
- **ARENA, MOST WINS:** most wins first, then fewer matches played, then earliest to reach that many wins. Each match counts once per hero; one phone's record is enough for both. Heroes with 0 wins are left off. It shows wins, matches and win percent.
- **Names:** the newest record wins (runs by end time, Arena by play time).

## Claim state and lookup (`Claims.kt`)

- **By code:** `ClaimCode.digestOf(typed)` gives null for an invalid code. Otherwise `RecordLookup.byCodeHash` finds the run row or Arena record, then `Claims.status` reads the `claims` collection.
- **By name:** `RecordLookup.byName(query, from, to)` matches human run rows and the writer's side of human Arena records (never a bot-mode phone's), newest first, inside an inclusive time window. The match is partial, ignores case, and tries both the recorded name and the hero's latest name. A blank query lists the whole window.
- **Claim states:** `UNCLAIMED`, `CLAIMED`, `CLAIMED_TWICE`.
- **Claimed twice.** A claim document is one per (code, host). If two offline hosts both mark the same code, both documents sync and the card shows "CLAIMED TWICE: …" with each host and time. A single host marking twice stays one claim.
- **Whoever holds the code wins.** A scan or typed code is the proof; the host never needs to know who the player is.

## Screens

### Phone: the prize code card

On VICTORY (under the run totals), DEFEAT, END RAID and the Arena result (Apple and Android). It has:
- "SAVE THIS CODE TO CLAIM A PRIZE";
- a QR code (CoreImage on Apple, `io.nayuki:qrcodegen` on Android; hard pixels on white with a quiet zone);
- the text code;
- a screenshot hint.

A run or match with a bot also says "Bots played, so this one isn't on the leaderboard." A claimed code shows "CLAIMED by …". A phone in bot mode never gets a card.

**Codes are monospaced.** The phone card, MY CODES and the host's code field use a monospaced font, not Pixelify. This is a deliberate exception: on a real iPad screen Pixelify's 2 and 8, and 5 and S, looked alike. Everything else keeps Pixelify and the palette. Numbers use `NumberText.grouped`.

### Phone: MY CODES and LEADERBOARD

Both open from System Configuration, PRIZES section.
- **MY CODES:** the selected hero's past codes only (matched by hero id; none with no hero selected, so a shared booth phone never shows the last player's codes), newest first. Each shows the date, RAID or ARENA, the outcome, "character · difficulty · score · table" (Arena: "vs opponent · damage"), the code and a QR toggle. A CLAIMED or CLAIMED TWICE badge shows when a claim has synced. An entry that no record holds shows "can't be claimed" and no code. CLEAR PLAYERS FROM DEVICE empties MY CODES (it clears `claimCodes`, `claimCodeNext` and the run commit key) and does not touch the synced records.
- **LEADERBOARD (phone):** read only. The filter is the table's event when the phone is at a table, otherwise the phone's own event, or ALL TIME; with no event set it shows all time. Boards: TOP TEAMS per difficulty, TOP DAMAGE, TOP HEALING, ARENA · MOST WINS. It updates live as records sync. On Android the event is read once when the screen opens.

### Host: LEADERBOARD and CLAIM

LEADERBOARD and CLAIM buttons are in the host's main column, and in System Configuration, PRIZES section. The host leaderboard shows the same boards in two columns.

**CLAIM** has three tabs:
- **SCAN:** the iPad camera reads the QR (AVFoundation `AVCaptureMetadataOutput`). It shows only when a camera exists, so the Mac host and the simulator have no SCAN. The host's `Info.plist` has `NSCameraUsageDescription`; the first use needs someone to tap Allow.
- **ENTER CODE:** the field keeps what the host types, upper-cased, never regrouped (it stops at 32 characters). Under it, "Reads as RR-XXXX-XXXX-XXX" shows the grouped reading in the monospaced font, plus a note such as "Code OK", or the characters that were left out (0, O, 1, I, L and symbols never appear in codes). It turns orange on a typo. A complete code that fails the check shows "This code has a typo". A leading `RR` is read as the prefix, unless the input is exactly 11 characters that pass the check on their own. So typing `RR-GMYK-V3XV-A63` key by key never shows a false typo. A valid code is hashed off the main thread and looked up.
- **SEARCH:** by character name and a window of 1 HOUR, TODAY, 7 DAYS or ALL. Results from search can't be claimed; ask the player for the code.

**Result card:** RAID or ARENA and the outcome, portrait, character, class, event, when, table and host code, team, difficulty, score, damage, healing and saves (Arena: opponent, damage, HP left), the bots note, and the claim state: UNCLAIMED, "CLAIMED by this host" or "CLAIMED by host #ABCD at T", or "CLAIMED TWICE: …".

**MARK CLAIMED** writes a `claims` document (`DO NOTHING`). The card updates from the synced data. A claimed code shows "Already claimed: don't give a second prize." and no button.

## Test switches

See guide 02. Host: `RR_STATS=leaderboard|claim`, `RR_CLAIM_MODE`, `RR_CLAIM_CODE`, `RR_CLAIM_QUERY`, `RR_CLAIM_WINDOW`, `RR_CLAIM_MARK=1`, `RR_REMOVE_BOT_RECORDS=list|1` (lists, then removes, bot-only records once, see "Removing bot-only records"). Player: `RR_STATS=codes|leaderboard`. Android: `--es stats codes|leaderboard`.

**When you restore a phone's prefs backup, drop `claimCodeNext`.** A restored backup brings back a code that a run already used, and the phone uses it again, so two runs share one hash and a lookup finds both. The same applies to `claimCodeNextRun`.

## Known gaps

See `09-known-gaps.md`, "Event stats, prize codes and leaderboard".
