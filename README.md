# Card Scanner

An Android app that adds trading cards to a list as fast as you can swap them under the camera, with their TCGplayer market price. It knows Magic: The Gathering, Pokémon and Disney Lorcana.

## Install it

1. On your phone, open the [latest release](../../releases/latest) and download `card-scanner.apk`.
2. Open the file. Android asks once whether your browser may install apps; allow it.
3. Start Card Scanner, download the card list (about 2 MB) and allow the camera.

It needs Android 8 or newer. To update, do steps 1 and 2 again: a new version installs over the old one and keeps your inventory.

## Scan a stack

Fix the phone about 15 cm above the table (a stack of books or a cheap phone stand is enough) and put one card after the other under it, on top of each other or swapping them. It doesn't matter if some lie upside down. You only have to wait for the beep:

| Sound | Outline | Meaning |
| --- | --- | --- |
| Short beep | Green | The picture is taken. Put the next card down. |
| Rising chime | Yellow | A card is worth at least the price you chose in the settings (at first $2). The screen says how many cards ago it was, so you can pull it out. |

Which cards they are is worked out in the background while you go on. If you are faster than the phone, their pictures wait in line.

- **What the app isn't sure about goes on the review pile, with its picture**: cards it couldn't recognize, and those whose exact printing is a guess. Go through it whenever you like; you don't need the cards for that.
- Two copies of the same card count as two, as long as you swap them. When you dig out a valuable card, the cards you uncover on the way aren't counted again.
- Every card has its number in the stack, so you can find it again.
- **Undo** takes back the last card, or puts back one you just removed. **Find** adds a card by name.
- **Save** moves the batch into your inventory, where you can search it and export any part of it as a spreadsheet.
- Only want to know what a stack is worth? **Discard this batch**, at the end of the list, throws it away without saving.

If cards aren't recognized: tap the picture to focus, turn on the light, or zoom in and hold the phone higher. A plain table that is neither white nor the color of the cards' borders helps the app to find their edges.

## Foil and condition

Both start at automatic. What the app tells you is a best guess, and says so: "looks Foil", "looks Lightly Played". Tap a card to correct it, or set the switches above the list if you scan a stack that is all foil, or all in the same condition.

**Foil** is recognized by the first of these that gives an answer:

1. The card list: most cards are only sold one way.
2. The mark that Magic prints between set code and language since 2015: a star on foils, a dot on others.
3. How the card shines. For that, the phone's light blinks once, but only when you leave a card lying for a moment after the beep. You can turn this off in the settings.
4. On Pokémon cards, the colors under the text in the one quick picture. In direct light, foil breaks up into colors that an ordinary card doesn't have there. So **if you feed cards quickly, keep the light on**: the button is on the camera picture. In soft room light most foils look like ordinary cards, and count as such.

**Condition** is measured at the edges of the front, by [TCGplayer's rules](https://help.tcgplayer.com/hc/en-us/articles/26141121045143). The camera can't judge the back, scratches or creases, nor cards without a plain border. Those count as Near Mint until you say otherwise.

## Good to know

- Prices are for English cards in near mint condition. The condition is recorded but doesn't change the price.
- Cards in other languages are found by their set and number, if they show them (most cards since 2015 do), and marked as a guess because the name can't confirm it. Choose the language before you scan them; the price is that of the English card.
- Magic cards from before June 1998 don't show their number, so most of them are marked as a guess.
- Scanning works without a connection. New prices are downloaded once a day.
- Pictures never leave the phone. Only those of cards on the review pile are kept, until you have settled or removed them. The inventory stays on your phone and in its own Android backup.
- If the guesses are often wrong, turn on **Show measurements** in the settings. The numbers below each card say what the guess is based on.

## How it fits together

| Folder | What it does |
| --- | --- |
| `catalog/` | Collects all cards and prices from [TCGCSV](https://tcgcsv.com) into one small file. GitHub runs it every evening and offers the file as the release `card-data`. |
| `core/` | Notices new cards, recognizes them from text, judges foil and wear, keeps batch and inventory, writes the spreadsheet. Plain Kotlin with tests. |
| `app/` | The Android app: camera, text recognition (ML Kit, on the phone), screens. |

Every push to `main` runs the tests, builds the app and replaces `card-scanner.apk` in the release `app`.

To build it yourself: `./gradlew :core:test :app:assembleRelease` (Java 17 and the Android SDK), and `python3 -m unittest discover -s catalog` for the card list script.

The repository has to be public, because the app downloads the price file without signing in. Nothing about your cards is ever uploaded.

**Before publishing this app in a store,** replace `app/signing/card-scanner.p12`. That key is public on purpose, so that every build installs over the last one, and must not be used for an app that strangers install.

## Credits

Card list and prices: [TCGCSV](https://tcgcsv.com), from TCGplayer. Typeface: Barlow ([SIL Open Font License](licenses/Barlow-OFL.txt)). Icons: Material Symbols (Apache License 2.0).

This is a private project. It is not made, endorsed or sponsored by TCGplayer, Wizards of the Coast, The Pokémon Company, Nintendo, Disney or Ravensburger.
