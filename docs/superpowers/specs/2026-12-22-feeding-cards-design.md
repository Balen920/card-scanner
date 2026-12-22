# Feeding cards: design

Asked for on 2026-12-22: "the goal will be to get it to recognize cards with even the quickest
scan", then: "it should quickly take the picture, then another thread should recognize in the
background while you keep feeding it", and "it'll flag ones that it didn't recognize for a 2nd
review, that way you can push through quickly while it works and go back through if needed".

This replaces how the first design decided when to add a card: there, a card had to be read before
it was added, so the person waited for the text recognition. Everything else of that design stays.

## What it does

1. **The camera takes a picture of every card put down**, as soon as the card lies there sharp, and
   beeps. That is the sign for the next card. The aim is under 0.2 s.
2. **A second thread works through the pictures in order**: which card, which printing, price,
   foil, condition. If cards come faster than that, their pictures wait in line. It has time to look
   again: upside down, at an enlargement of the small print, and at another picture of the same card
   if there is one.
3. **What it isn't sure about goes on the review pile, with its picture**: cards that weren't
   recognized at all, and those whose exact printing is a guess. They can be settled at any later
   time, without the card at hand.
4. Cards worth pulling out get their own sound when they are recognized. By then the next card may
   be on top, so the screen says how many cards ago it was. Every card has its number in the batch.

## When a picture is taken

The picture decides, not the text: a card is new when the picture changed a lot since the last one
was taken (a hand, another card) and is still again. It has to be sharp, or else have had a moment
to become so. And it has to show a card: four edges in the right place.

Where no edges can be made out (a card in the hand, a sleeve, a table of the same color), a picture
is taken silently. It counts, with a late beep, only if a card is recognized in it. That also keeps
empty tables and hands from being counted.

A blurred picture is kept at once, but the beep waits up to a quarter of a second for a sharper one.
If the card is gone by then, the kept picture has to do: a card that was put down is never lost just
because somebody was too quick.

As before, every swap counts, copies in a row too, and a nudge doesn't.

## Foil and condition

Both are found out in the background. The printed mark, the card list and the edges need nothing but
the picture, and strong foil on Pokémon cards shows in it, too, if the phone's light stays on. Only
comparing how a card shines needs the light to blink. That happens when a card is left lying for a
moment after the beep, never while cards are being fed quickly.

## Pictures

Pictures never leave the phone. The only ones kept are those on the review pile, straightened and
small, until that card is settled or removed.

## Decided while building

- **Digging for a valuable card doesn't count the others again.** By the time the chime sounds,
  other cards may lie on top. Pulling the card out uncovers it, and the one below, for a moment,
  and then the top one is put back. After a chime, those exact printings don't count again until a
  few more cards have followed. Copies that follow directly still count.
- **A discarded batch takes its unrecognized cards with it**, because it is meant for stacks that
  aren't yours. When a batch is saved, they stay on the review pile, and join a later batch once
  somebody has looked them up.
- **Going through the review pile, the next card opens by itself.**
- **The camera stays at 30 pictures a second**, where it would otherwise go down to 15 in a dim
  room, with exposures long enough to blur a card that is being put down.
- **Two looks before giving up**: the whole card, then an enlargement of title and small print.
  When the text makes no sense, both are tried upside down as well. Cards in a stack usually lie the
  same way round, so the next card is first read the way the last one lay.
  Undoing blur by sharpening was tried and dropped; it helped with hardly any picture.
- **Room for twelve pictures.** When they are all waiting, there is no beep until one is free.

## How it was checked

- 341 tests, among them whole stacks played to the part that decides when to take a picture:
  three cards a second, blurred ones, copies, nudges, shaky hands, changing light.
- The app's own camera code, compiled with stand-ins for Android, was shown 44 photos of real cards
  one after the other, turned and with padding as phones deliver them. RapidOCR read the text in
  place of ML Kit, slowed down to what ML Kit takes. The beep came 0.1 s after a card lay there. At
  3.4 cards a second (0.13 s at rest) all 44 counted; at 4.3 it was 39. Every card face got the
  right name, the exact printing was right or flagged, and the four card backs among them ended up
  on the review pile. Turned upside down, 39 of the 40 card faces were recognized, too.
- The 107 pictures of the first check again, with only one look at each: none was wrong and certain.

## Known limits

- None of this has run on a phone yet. How quickly a phone's camera focuses on the next card, and
  how long ML Kit takes, are the big unknowns. "Show measurements" in the settings tells.
- A swap that changes less than a third of the picture isn't noticed.
