# Foil and condition from the camera: design

Asked for on 2026-12-22, right after the first version: "cameras are good enough now that
it should be able to determine a best guess at condition", and "I don't see why a camera
can't see the foil, it's going to have a certain reflective marker that a normal card would
not." This replaces the non-goal "no automatic foil or condition detection" of the first
design. The anti-goal stays: nothing here may make scanning slow or need a tap.

## What it does

- **Foil** starts at *Auto*. *All foil* and *No foil* stay available for sorted stacks.
- **Condition** starts at *Auto*: a best guess from what the front shows. Any grade can
  still be fixed for a whole stack.
- Both are guesses, and say so: "looks Foil", "looks Lightly Played". A tap corrects them.
  What the card itself proves (only sold one way, or a printed foil mark) is not a guess.
- When a guess can't be made, the card is added as before: ordinary version, Near Mint.
- If a card turns out to be a foil worth pulling out, it gets the usual sound and color.

## How foil is recognized

In this order, stopping at the first answer:

1. **The card list.** Six in ten printings are only sold one way.
2. **The printed mark.** Since the 2015 core set, Magic prints a star between set code and
   language on foils and a small dot on other cards. The star is more than twice as high.
3. **The shine.** Two pictures of an ordinary card under different light differ by a factor
   and an offset (more light, white gloss) that change only gradually across the card. Foil
   reflects in patches and colors of its own. So: cut the card into small windows, explain
   the second picture by the first in each of them, and look at what stays unexplained.
   Different light comes from a hand moving the phone or, if needed, from **blinking the
   phone's light once**. Only cards that exist both ways and have no printed mark need that:
   Pokémon, Lorcana, and Magic before 2015. It can be switched off.

   Pokémon's "Reverse Holofoil" shines around the picture and in the text, "Holofoil" in
   the picture, so the two areas are judged separately.

Considered and dropped: a trained image classifier (no labeled video to train it on, and it
would have to learn every new foil pattern), and comparing with a reference picture from the
internet (needs a connection, and many reference pictures show the foil itself).

## How condition is guessed

By TCGplayer's published conditioning standards, because the prices are theirs too. They
grade by measurements, which suits a camera:

| | Points | Edge wear, each stretch | Wear deeper than 0.5 mm, each spot |
| --- | --- | --- | --- |
| Slight | 1 | up to 20 mm | up to 2.5 mm², at best LP |
| Minor | 2 | up to 80 mm, at best LP | up to 10 mm², at best MP |
| Moderate | 4 | up to 160 mm, at best MP | up to 40 mm², at best HP |
| Major | 8 | longer, at best HP | larger: damaged |

Gaps of up to 5 mm don't end a stretch. Up to 3 points is Near Mint, 6 Lightly Played,
12 Moderately Played, 24 Heavily Played.

The app finds the card's four edges in the picture, works out its ideal outline, and
measures all the way round how far the border's color has receded from it.

What it can't judge, and doesn't pretend to: the back, scratches, creases and dirt; cards
without a plain border; borders that don't stand out from the table. A clearly worn front is
still the most common reason for a lower grade.

Considered and dropped: a photo at full resolution (slow, and half a second of waiting per
card), and grading with a trained model (no public set of photos with trustworthy grades).

## Non-goals

No price adjustment for condition, no grading-company scores, no check of the back.
