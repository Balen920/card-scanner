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
   twice: at an enlargement of the small print, at another picture of the same card if there is one,
   and upside down.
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

As before, every swap counts, copies in a row too, and a nudge doesn't.

## Foil and condition

Both are found out in the background. The printed mark, the card list and the edges need nothing but
the picture. Only comparing how a card shines needs the light to blink. That happens when a card is
left lying for a moment after the beep, never while cards are being fed quickly.

## Pictures

Pictures never leave the phone. The only ones kept are those on the review pile, straightened and
small, until that card is settled or removed.
