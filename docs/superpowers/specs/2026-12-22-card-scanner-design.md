# Card Scanner: design

Approved on 2026-12-22. The section "What it does" is the approved design. Everything
under "How it works" was decided while planning and building.

## Intent

The owner wants to get through stacks of trading cards quickly: point an Android phone
at a card, have it recognized from the live camera view, priced, and added to an
inventory, without stopping to take a photo of each one. Games: Magic, Lorcana,
Pokémon, with room for more.

He did not say what happens to the cards after a stack is scanned (selling, or
keeping a record), so the app serves both lightly: an inventory with totals, plus
a spreadsheet export.

## What it does (approved)

- **Opens straight into the scanner.** Hold a card under the phone, or prop the
  phone up and slide cards under it. In about a second it beeps, buzzes and adds
  the card to the current batch with its set, number and price. No button per card.
- **Handles mixed stacks.** The game is worked out from the card. It can be locked
  to one game.
- **Finds the exact printing when the card shows it** by reading the set and
  collector number. When a card doesn't show them (mostly old Magic) it picks the
  likeliest printing and flags it, and a tap opens the other printings.
- **Counts duplicates.** Two copies in a row both get added: a card is added on
  every swap, not only when the name changes. Undo removes the last one.
- **Foil, condition and language are switches that stay set.** They start at
  non-foil, Near Mint, English.
- **Flags valuable cards.** Anything at or over a chosen price (starts at $2) gets
  a different sound and a highlight. A running total sits at the top.
- **Saves batches into an inventory**, searchable by game, set and name, with a
  total value, and any part of it can be exported as a spreadsheet file.
- **TCGplayer market prices in US dollars, updated daily and stored on the
  phone**, so scanning and pricing work with no signal.

## Non-goals

No selling integrations, ~~no automatic foil or condition detection~~ (added the same
day, see `2026-12-22-foil-and-condition-design.md`), no price adjustment for condition, no non-English prices, no accounts or cloud sync, no
iPhone version, no Play Store listing. Tokens, art cards and sealed products are
left out of the card list.

**Anti-goal:** an app that is accurate but slow. If he has to touch the screen
for an ordinary modern card, it has failed.

## Approaches

**Recognizing a card**

1. *Read the printed text on the phone (chosen).* The name plus the collector
   number identifies nearly every card printed since 1998, works offline, costs
   nothing per scan, and needs no training when a new set comes out. Trades off:
   old Magic cards with no number need a tap to confirm the printing.
2. *Compare the artwork against a picture library.* Handles worn or unnumbered
   cards, but needs about 150,000 reference pictures processed and shipped, and
   reprints that share artwork still need the number read.
3. *Send frames to an online AI service.* Least work, but slow, costs money per
   card, and fails at a card show with no signal.

**Card list and prices**

1. *A daily job on GitHub builds one file and the phone downloads it (chosen).*
   Free, one source (TCGCSV) for every game, and it follows TCGCSV's rules: sync
   once a day, and don't call them from the app itself. Trades off: needs a public
   GitHub repository.
2. *The phone fetches from the card sites itself.* No repository, but TCGCSV asks
   apps not to, and there is no bulk Pokémon price source without it, so offline
   Pokémon prices would not work.
3. *A paid price service.* Monthly cost for the same TCGplayer numbers.

## How it works

- **Native Android app in Kotlin.** Camera through CameraX, on-device text
  recognition through Google's ML Kit (bundled, works offline), screens in Jetpack
  Compose. Android 8 and up.
- **Three parts.** `core` holds all the thinking (reading text into card fields,
  matching, deciding when a card was swapped, spreadsheet writing) in plain Kotlin
  so it can be tested without a phone. `app` is the camera, screens and storage.
  `catalog` is the Python script that builds the daily file.
- **One identifier.** Every printing is keyed by its TCGplayer product number,
  which is the same across games, prices, pictures and links.
- **Matching.** Names are matched loosely (tolerating misread letters), then the
  collector number, set code, set total and copyright year pick the printing. A
  number only counts when it agrees with the name, so one misread digit can't add
  the wrong card.
- **Likeliest printing** when nothing settles it: the cheapest ordinary printing
  that fits what was read. Cheapest is usually the most common, and it avoids
  overstating value. It is flagged unless the card has only one ordinary printing.
- **Swap detection** (replaced by `2026-12-22-feeding-cards-design.md`, where a picture is
  taken before the card is read). A card counts as gone when more than a third of the picture
  differs from it for 0.15 seconds, as when a hand reaches in or another card slides
  over it, or when the text says it is another card. Shaking the phone over one card,
  glare, or refocusing does not add it twice.
- **Foil switch per game.** Off means the ordinary version of that card, which for
  some Pokémon rares is the holo. On means foil (Magic, Lorcana) or reverse holo
  (Pokémon).
- **Finding by name.** The same list that shows other printings can be searched,
  so a card the camera can't read can still be added.
- **Export is an .xlsx** with every column sized to its longest entry.
- **Signing.** Builds are signed with a key kept in the repository, so a new build
  installs over the old one and keeps the inventory. Before any public release
  this must be replaced with a private key.
- **Backup.** The inventory is included in Android's own backup. The card file is
  not, since it can be downloaded again.

## What is left to the builder

Screen layout and styling, exact thresholds in matching and swap detection
(tuned by tests), file formats inside the app.

## Decided while building

- **Cards whose name fits nothing** are recognized by their exact set and number after
  three equal readings, and always flagged. That covers other languages and titles
  that are drawn too fancifully to read.
- **Part of a name is enough when number and set total fit exactly.** Pokémon's "EX"
  is a logo and "Team Rocket's" is small print, so often only "Mewtwo" can be read.
- **The camera starts at 2x zoom.** Without zoom a card fills the outline from about
  8 cm away, too close for many phones to focus.
- **A batch can be discarded** instead of saved, for finding out what a stack is worth.
- **A removed card can be put back**, in the batch with Undo and in the inventory with
  "Put back".

## How it was checked

- 177 tests for recognition, swap detection, storage and export; 26 for the card list
  script.
- 107 real card pictures (Magic, Pokémon, Lorcana), shown to a simulated camera and read
  by RapidOCR in place of ML Kit: 105 were the right card, 2 were wrong and flagged, none
  was wrong and certain.
- The camera code with simulated sideways, upside-down and padded pictures; the download
  code against a local server with broken, outdated and incomplete files.
- The app was compiled against the libraries' published signatures, not yet run.

## Known limits

- The camera, the screens and ML Kit haven't been tried on a phone yet. The thresholds in
  `ScanTuning` are the most likely thing to need adjusting.
- Japanese cards use other sets and numbers, which this card list doesn't contain.
