# Card Scanner Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** An Android app that recognizes trading cards from the live camera view, prices them offline, and keeps an inventory.

**Architecture:** `catalog/` (Python) builds one compact card-and-price file a day on GitHub. `core/` (plain Kotlin, no Android) loads that file and turns recognized text into cards, decides when a card was swapped, stores the inventory through a tiny database interface, and writes spreadsheets. `app/` is the camera, screens, sounds and storage on top of `core`.

**Tech Stack:** Python 3 standard library only; Kotlin 2.1.10, Gradle 8.11.1, Android Gradle Plugin 8.9.3, Compose BOM 2025.05.01, CameraX 1.4.2, ML Kit text recognition 16.0.1 (bundled), WorkManager 2.10.0, Coil 2.7.0, JUnit 4.13.2.

**Spec:** `docs/superpowers/specs/2026-12-22-card-scanner-design.md`

## Global Constraints

- minSdk 26, compileSdk 36, targetSdk 35, portrait only.
- Package and application id: `io.github.balen920.cardscanner`; core package `cardscanner.core`.
- Card key everywhere: the TCGplayer product number (`Int`).
- Prices: TCGplayer market price in whole US cents; low price when there is no market price; `null` when neither exists. Never show a missing price as $0.00.
- Starting values: non-foil, Near Mint, English, alert at $2.00.
- TCGCSV rules: one sync a day, only when `last-updated.txt` changed, at least 100 ms between requests, own User-Agent, never called from the app.
- `core` must not import anything from Android.
- No network needed for scanning or pricing once the card file is on the phone.

## Review Focus

Inputs the spec implies but doesn't spell out, most likely first. Each has a test in the task named.

1. The card is nudged, re-aimed or refocused right after the beep: it must not be added twice (Task 5).
2. Something that isn't in the list is under the camera (a token, a foreign card, a playmat, rules text alone): nothing is added, rather than a wrong card (Task 4).
3. The daily download is cut off or damaged: the phone keeps using the card file it had (Tasks 1 and 2 reject it; Task 8 swaps only after checking).
4. A card has no price, or vanishes from a later card file: it stays in the inventory with its last known price or none, and totals still add up (Task 6).
5. The app is closed in the middle of a stack: the batch is still there (Task 6).

## Files

```
catalog/build_catalog.py          sync + clean + write the card file
catalog/test_build_catalog.py
core/src/main/kotlin/cardscanner/core/
  Game.kt  Fold.kt  Catalog.kt  NameIndex.kt      card list and name lookup
  CardReader.kt                                   text lines -> names, numbers, set codes, years
  Matcher.kt                                      readings -> one printing, sure or unsure
  LumaGrid.kt  ScanSession.kt                     picture change, when to add
  Finishes.kt  Money.kt                           which price applies, formatting
  Db.kt  InventoryStore.kt                        batch and inventory
  XlsxWriter.kt  InventoryExport.kt               spreadsheet
core/src/test/kotlin/cardscanner/core/*Test.kt
app/src/main/...                                  camera, screens, download, sounds
.github/workflows/build.yml  card-data.yml
README.md
```

---

### Task 1: The daily card file

**Files:** Create `catalog/build_catalog.py`, `catalog/test_build_catalog.py`

**Interfaces — Produces:** `catalog.tsv.gz`, UTF-8, tab-separated, one record per line, and `catalog.json`:

```
V  1  <built ISO time>  <source ISO time>
F  <finish index>  <finish name>
S  <set index>  <game code>  <printed code>  <name>  <yyyy-mm-dd>  <s if supplemental>
N  <name index>  <game code>  <display name>  [<alias> ...]
P  <product id>  <name index>  <set index>  <number>  <rarity>  <variant>  <finish:cents;...>
E  <number of P lines>
```

Game codes `mtg`, `pkm`, `lor` = TCGCSV categories 1, 3, 71. `catalog.json`: `{"format":1,"built":…,"source":…,"sha256":…,"bytes":…,"cards":{…}}`.

- [ ] **Step 1: Write failing tests** (unittest) for:
  - `clean_name("mtg", …)`: `Plains (0272) - Full Art` → `Plains`, variant `Full Art`; `The Wandering Rescuer (Showcase) (Textured Foil)` → variant `Showcase, Textured Foil`; `Come Back Wrong (0086)` → no variant; `Dollmaker's Shop // Porcelain Gallery (Borderless)` → aliases for both halves.
  - `clean_name("pkm", …)`: `Charizard ex - 125/197` → `Charizard ex`; `Professor's Research (Professor Magnolia)` → `Professor's Research`; `Nidoran F` keeps its display name.
  - `clean_name("lor", …)`: `Elsa - Spirit of Winter (Enchanted)` → `Elsa - Spirit of Winter`.
  - Sealed products (no Number), tokens (rarity `T`) and `Art Series:` groups are dropped.
  - `cents()`: market 0.13 → 13; market null and low 0.05 → 5; both null → `None`; 1002.745 rounds half up.
  - A full build from a fake fetcher writes the format above, ends with a matching `E` line, and the manifest hash matches the file.
  - A group that fails to download aborts the whole build (no partial file); a build with under half the previous card count for any game aborts.
  - Nothing is rebuilt when the source time equals the published manifest's.
- [ ] **Step 2:** `python3 -m unittest discover catalog` → fails (module missing).
- [ ] **Step 3:** Implement `clean_name(game, raw) -> (display, variant, aliases)`, `cents(price) -> int|None`, `build(fetch, now) -> Catalog`, `write(catalog, out_dir)`, `main()`; `Fetcher.get_json(path)` sleeps 0.12 s between calls and retries 3 times.
- [ ] **Step 4:** Tests pass. **Step 5:** Commit.

### Task 2: Loading the file and finding names

**Files:** Create `Game.kt`, `Fold.kt`, `Catalog.kt`, `NameIndex.kt` + tests

**Interfaces — Produces:**

```kotlin
enum class Game(val code: String, val title: String) { MAGIC, POKEMON, LORCANA }
object Fold { fun normalize(s: String): String; fun fold(s: String): String }
class CardSet(index, game, code, name, released: String, supplemental: Boolean) { val year: Int }
class CardName(index, game, display, aliases: List<String>)
class FinishPrice(val finish: String, val cents: Int?)
class Printing(id, name: CardName, set: CardSet, number, rarity, variant, prices: List<FinishPrice>) { val numberKey: String; val totalKey: String? }
class Catalog { val builtAt; val size; fun printing(id: Int): Printing?; fun printingsOf(name: CardName): List<Printing>;
  fun byNumber(game: Game, numberKey: String): List<Printing>; fun setsByCode(game: Game, code: String): List<CardSet>;
  fun findNames(text: String, game: Game?, limit: Int): List<NameHit>; fun suggest(query: String, limit: Int): List<CardName>
  companion object { fun read(input: InputStream): Catalog } }   // throws CatalogFormatException
class NameHit(val name: CardName, val score: Float)
```

- [ ] **Step 1: Failing tests:** accents, apostrophes and hyphens normalize (`Flabébé` = `flabebe`, `Urza's` = `urzas`, `All-Questioning` = `all questioning`); `0/O`, `1/l/I`, `5/S`, `8/B`, `rn/m` fold together; a round trip of a small file; a file without its `E` line, with a wrong count, or with format 2 throws; `numberKey` of `001/102` is `1` with total `102`, `TG12/TG30` is `TG12`/`TG30`, `SWSH020` is `SWSH20`; `Lightnlng Bo1t 0` finds `Lightning Bolt` first with score ≥ 0.85; `Lightning Bolt` beats `Lightning`; `Exile target creature` scores the card `Exile` under 0.75; a 1-letter name (`N`) can be found.
- [ ] **Step 2:** fail. **Step 3:** Implement. Name lookup: trigram index per game, then the best alignment of the name inside the line (edit distance with free ends), scaled down when the name covers little of the line. **Step 4:** pass. **Step 5:** Commit.

### Task 3: Reading a card's text

**Files:** Create `CardReader.kt` + test

**Interfaces — Consumes:** Task 2. **Produces:**

```kotlin
class OcrLine(val text: String, val left: Float, val top: Float, val right: Float, val bottom: Float)  // 0..1 inside the card outline
class NumberToken(val number: String, val total: String?, val setCode: String?, val strong: Boolean)
class Reading(val names: List<NameHit>, val numbers: List<NumberToken>, val setCodes: Set<String>, val year: Int?, val oldMagic: Boolean, val hints: Map<Game, Int>)
class CardReader(catalog: Catalog) { fun read(lines: List<OcrLine>, lock: Game?): Reading }
```

- [ ] **Step 1: Failing tests** with real layouts: Magic 2024 (`U 0045` / `DSK • EN MIRANDA MEEKS`), Magic 2016 (`123/274 R` / `KLD • EN`), Magic 2003 (`™ & © 1993-2003 Wizards of the Coast, Inc. 123/143`), Magic 1995 (`Illus. © Christopher Rush`, `© 1995 Wizards…`, no number), Pokémon (`BASIC Pikachu HP 60`, `025/198`, `TG12/TG30`, `SWSH020`, `4/102`), Lorcana (`ELSA` over `Snow Queen`, `42/204 • EN • 1`); misread digits (`O25/l98`); creature `3/3` and `10/10` are not treated as strong numbers.
- [ ] **Steps 2-5:** fail, implement, pass, commit.

### Task 4: Choosing the printing

**Files:** Create `Matcher.kt`, `Finishes.kt`, `Money.kt` + tests

**Interfaces — Consumes:** Tasks 2, 3. **Produces:**

```kotlin
class CardMatch(val printing: Printing, val certain: Boolean, val nameScore: Float)
class Matcher(catalog: Catalog) { fun resolve(readings: List<Reading>): CardMatch? }
object Finishes { fun pick(prices: List<FinishPrice>, foil: Boolean): FinishPrice? }
fun formatCents(cents: Int?): String   // "$1,234.50", "No price"
```

- [ ] **Step 1: Failing tests:** set code + number picks the showcase over the regular; number + total picks between two old sets; `Charizard` read without its `ex` plus `125/197` gives `Charizard ex`; a number that fits no printing of the name is ignored; a name with one printing is certain without a number; no number → cheapest ordinary printing, `certain = false`; `© 1995` narrows to 1995 sets; old-Magic cue prefers sets before June 1998; rules text only, random words, and an unknown name return null; foil off/on for normal+foil, normal+reverse, holo+reverse, holo only.
- [ ] **Steps 2-5:** fail, implement, pass, commit.

### Task 5: When to add a card

**Files:** Create `LumaGrid.kt`, `ScanSession.kt` + tests

**Interfaces — Consumes:** Tasks 3, 4. **Produces:**

```kotlin
class LumaGrid { fun changeFrom(other: LumaGrid): Float; companion object { fun sample(buf: ByteBuffer, rowStride: Int, width: Int, height: Int): LumaGrid } }
sealed interface ScanUpdate { Waiting; Looking(guess: String?); Added(match: CardMatch); Holding(match: CardMatch) }
class ScanSession(catalog: Catalog, tuning: ScanTuning = ScanTuning()) { var lock: Game?; fun onPicture(grid: LumaGrid, timeMs: Long); fun onText(lines: List<OcrLine>, timeMs: Long): ScanUpdate; fun reset() }
```

- [ ] **Step 1: Failing tests** driving the session with timed frames: a clear card is added once within 2 readings and never again while it stays; card A then card B adds both; A, hand over it, A again adds two; A nudged right after being added adds one; A shaken while still readable adds one; A unreadable from glare for under 1.5 s with a still picture adds one; name readable but number never → added unsure after about 0.9 s; brightness change alone is not a picture change; nothing on the table adds nothing.
- [ ] **Steps 2-5:** fail, implement, pass, commit.

### Task 6: Batch and inventory

**Files:** Create `Db.kt`, `InventoryStore.kt` + test

**Interfaces — Consumes:** Task 2, `Finishes`. **Produces:**

```kotlin
interface Db { fun run(sql: String, vararg args: Any?): Int; fun insert(sql: String, vararg args: Any?): Long; fun <T> query(sql: String, vararg args: Any?, map: (Row) -> T): List<T>; fun <T> transaction(block: () -> T): T }
enum class Condition(val short: String, val title: String) { NM, LP, MP, HP, DMG }
class CardLine(rowId, cardId, game, name, setCode, setName, number, rarity, variant, finish, condition, language, qty, cents: Int?, unsure, time)
class InventoryFilter(text: String, game: Game?, setName: String?, sort: Sort)
class Totals(val cards: Int, val cents: Long, val unpriced: Int)
class InventoryStore(db: Db) { create(); addScan(...): CardLine; batch(); batchTotals(); undo(): CardLine?; update(line); remove(line); saveBatch(); inventory(filter); inventoryTotals(filter); setNames(game); reprice(catalog) }
```

- [ ] **Step 1: Failing tests:** undo removes only the latest scan; saving a batch merges with identical cards already owned (same printing, finish, condition, language) and empties the batch; reopening the database keeps an unsaved batch; search by name, set and number words; totals skip unpriced cards and count them; reprice changes prices, keeps the last price for a printing that disappeared; editing a card to match another row merges them; 5,000 scans save in one go.
- [ ] **Steps 2-5:** fail, implement, pass, commit.

### Task 7: Spreadsheet export

**Files:** Create `XlsxWriter.kt`, `InventoryExport.kt` + tests

**Interfaces — Produces:** `object InventoryExport { fun write(lines: List<CardLine>, out: OutputStream) }`

Columns: Game, Name, Set, Set code, Number, Version, Rarity, Finish, Condition, Language, Quantity, Price each, Total, TCGplayer link. Header row frozen with filters, prices as currency, a totals row, each column exactly as wide as its longest entry.

- [ ] **Step 1: Failing tests:** the file opens as a zip with the parts Excel requires; `&`, `<`, quotes and accents survive; a missing price is an empty cell; column width follows the longest entry; the total is a live formula. Then open the result with openpyxl and LibreOffice.
- [ ] **Steps 2-5:** fail, implement, pass, commit.

### Task 8: Android project, storage and daily update

**Files:** Create Gradle files, `app/src/main/AndroidManifest.xml`, `CardScannerApp.kt`, `data/AndroidDb.kt`, `data/CatalogStore.kt`, `data/CatalogWorker.kt`, `data/Prefs.kt`

- [ ] `CatalogStore`: `state: StateFlow<CatalogState>` (`Missing`, `Loading`, `Ready(catalog)`, plus `updating` and `lastError`), `load()`, `update(force: Boolean)`. Downloads to a temporary file, checks size, SHA-256 and that `Catalog.read` succeeds, and only then replaces the old file; then `InventoryStore.reprice`.
- [ ] Worker once a day on an unmetered network; the app also checks at start when the file is over 20 hours old.
- [ ] Backup rules include the inventory and settings, exclude the card file.

### Task 9: Camera

**Files:** Create `camera/CardCamera.kt`, `camera/FrameAnalyzer.kt`, `Feedback.kt`, sounds in `res/raw`

- [ ] CameraX preview + analysis at 4:3, about 1600×1200, latest frame only. Every frame feeds `onPicture`; whenever recognition is idle, the area inside the outline is copied and sent to ML Kit, and the lines go to `onText` in card-outline coordinates.
- [ ] Light, 1×/1.5×/2× zoom, tap to focus. Permission request with a plain explanation and a path to settings when it was refused for good.
- [ ] Three sounds: added, valuable, needs a look. Short buzz with each.

### Task 10: Screens

**Files:** Create `ui/Theme.kt`, `ui/ScanViewModel.kt`, `ui/ScanScreen.kt`, `ui/CardSheet.kt`, `ui/InventoryViewModel.kt`, `ui/InventoryScreen.kt`, `ui/SettingsScreen.kt`, `MainActivity.kt`

- [ ] Scan: camera with outline and current guess, total and count, game lock, Foil / condition / language, recent cards newest first with unsure ones marked, Undo, Save batch, find by name.
- [ ] Card sheet: other printings with pictures, finish, condition, language, quantity, remove, TCGplayer link.
- [ ] Inventory: search, game filter, set filter, sort, total, export what is shown.
- [ ] Settings: alert price, sound, vibration, card file date with Update now, credits.

### Task 11: Building on GitHub

**Files:** Create `.github/workflows/build.yml`, `.github/workflows/card-data.yml`, `README.md`, signing key, Gradle wrapper

- [ ] `build.yml`: on push, run core tests, build the release APK, attach it to the `app` release. `card-data.yml`: daily at 21:20 UTC and on demand, run `build_catalog.py`, attach both files to the `card-data` release, and re-enable itself so GitHub doesn't switch it off after 60 quiet days.
- [ ] The app's download address is baked in from `GITHUB_REPOSITORY`.

### Task 12: Prove it end to end

- [ ] Whole-catalog check: every Pokémon and Magic card obtainable from public data, with simulated misreads, goes through `CardReader` + `Matcher`; record right / unsure / wrong rates. Wrong and certain must stay under 0.5%.
- [ ] Rendered card faces through a real text-recognition engine, then through the session as a simulated stack with swaps, duplicates and nudges.
- [ ] Type-check `app/` against declarations written from Google's published API lists, since the Android libraries can't be downloaded here. Then a real build on GitHub once the repository exists.
