# Card Scanner

An Android app that adds trading cards to a list as fast as you can swap them under the camera, with their TCGplayer market price. It knows Magic: The Gathering, Pokémon and Disney Lorcana.

## Install it

1. On your phone, open the [latest release](../../releases/latest) and download `card-scanner.apk`.
2. Open the file. Android asks once whether your browser may install apps; allow it.
3. Start Card Scanner, download the card list (about 2 MB) and allow the camera.

It needs Android 8 or newer. To update, do steps 1 and 2 again: a new version installs over the old one and keeps your inventory.

## Scan a stack

Fix the phone about 15 cm above the table (a stack of books or a cheap phone stand is enough), and swap cards under it. Each card is added once, by itself:

| Sound | Outline | Meaning |
| --- | --- | --- |
| Short beep | Green | Added |
| Rising chime | Yellow | Added, and worth at least the price you chose in the settings (at first $2). Pull it out. |
| Low double beep | Purple | Added, but which printing it is is a guess. Tap it to choose. |

- Two copies of the same card count as two, as long as you swap them.
- **Undo** takes back the last scan, or puts back a card you just removed. **Find** adds a card by name.
- Foil, condition and language apply to every card from then on, until you change them.
- **Save** moves the batch into your inventory, where you can search it and export any part of it as a spreadsheet.
- Only want to know what a stack is worth? **Discard this batch**, at the end of the list, throws it away without saving.

If cards aren't recognized: tap the picture to focus, turn on the light, or zoom in and hold the phone higher.

## Good to know

- **Foil can't be seen by the camera**, so switch it on before you scan foils.
- Prices are for English cards in near mint condition. The condition you choose is recorded but doesn't change the price.
- Cards in other languages are found by their set and number, if they show them (most cards since 2015 do), and marked as a guess because the name can't confirm it. Choose the language before you scan them; the price is that of the English card.
- Magic cards from before June 1998 don't show their number, so most of them are marked as a guess.
- Scanning works without a connection. New prices are downloaded once a day.
- Camera pictures are read on the phone and never stored or sent. The inventory stays on your phone and in its own Android backup.

## How it fits together

| Folder | What it does |
| --- | --- |
| `catalog/` | Collects all cards and prices from [TCGCSV](https://tcgcsv.com) into one small file. GitHub runs it every evening and offers the file as the release `card-data`. |
| `core/` | Recognizes cards from text, notices swaps, keeps the inventory, writes the spreadsheet. Plain Kotlin with tests. |
| `app/` | The Android app: camera, text recognition (ML Kit, on the phone), screens. |

Every push to `main` runs the tests, builds the app and replaces `card-scanner.apk` in the release `app`.

To build it yourself: `./gradlew :core:test :app:assembleRelease` (Java 17 and the Android SDK), and `python3 -m unittest discover -s catalog` for the card list script.

The repository has to be public, because the app downloads the price file without signing in. Nothing about your cards is ever uploaded.

**Before publishing this app in a store,** replace `app/signing/card-scanner.p12`. That key is public on purpose, so that every build installs over the last one, and must not be used for an app that strangers install.

## Credits

Card list and prices: [TCGCSV](https://tcgcsv.com), from TCGplayer. Typeface: Barlow ([SIL Open Font License](licenses/Barlow-OFL.txt)). Icons: Material Symbols (Apache License 2.0).

This is a private project. It is not made, endorsed or sponsored by TCGplayer, Wizards of the Coast, The Pokémon Company, Nintendo, Disney or Ravensburger.
