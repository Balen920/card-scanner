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
- When a guess can't be made, the card is added as before: ordinary version, Near Mint. That
  includes most foils that are fed quickly in soft light, because the light only blinks for a card
  that is left lying.
- If a card turns out to be a foil worth pulling out, it gets the usual sound and color.

## How foil is recognized

In this order, stopping at the first answer:

1. **The card list.** Six in ten printings are only sold one way.
2. **The printed mark.** Since the 2015 core set, Magic prints a star between set code and
   language on foils and a small dot on other cards. The star is more than twice as high.
3. **The shine.** On an ordinary card, other light changes all colors of a small area by the same
   factor, and adds a white gloss that fades gradually. Foil reflects in patches and colors of
   its own. So: line up two pictures of the card taken in different light, take out everything
   gradual in windows of 3 cm, plot what is left of one against the other, and see how far the
   points are from lying on a line. If the light was the same both times, that says nothing, so
   it doesn't count. Different light comes from **blinking the phone's light once**, about a third
   of a second, when a card is left lying. Only cards that exist both ways and have no printed
   mark need that: Pokémon, Lorcana, and Magic before 2015. It can be switched off.

   Pokémon's "Reverse Holofoil" shines around the picture and in the text, "Holofoil" in
   the picture, so the two areas are judged separately.
4. **Stray colors in a single picture**, for cards that are gone before the light can blink. Under its
   text, a Pokémon card is printed in shades of one color. Take out what changes gradually, and the
   colors lie on a line. On foil, direct light breaks up into many colors that don't. This needs
   direct light, so the phone's light should stay on while cards are fed quickly; the app
   remembers that it was on. Not for Energy cards, which have a picture there, and not yet for
   Magic and Lorcana, because no photo shows how much foil they have under the text.

Considered and dropped: a trained image classifier (no labeled video to train it on, and it
would have to learn every new foil pattern), and comparing with a reference picture from the
internet (needs a connection, and many reference pictures show the foil itself).

Not good enough by themselves, but worth another look once there is real footage of cards being fed:
black text looks paler on some foils (on others it doesn't, and blur has the same effect), and a foil
card's border has another brightness than those of ordinary cards on the same table.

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
measures all the way round how far the border's color has receded from it. One picture has to do
when cards are fed quickly. If a card stays, wear has to show in a second one, too.

What it can't judge, and doesn't pretend to: the back, scratches, creases and dirt; cards
without a plain border; borders that don't stand out from the table. A clearly worn front is
still the most common reason for a lower grade.

Considered and dropped: a photo at full resolution (slow, and half a second of waiting per
card), and grading with a trained model (no public set of photos with trustworthy grades).

## Non-goals

No price adjustment for condition, no grading-company scores, no check of the back.

## How it was checked

- **Printed mark:** 22 photos of real Magic cards, two of them foil, with the letters' boxes drawn
  loosely and tightly in 5,280 ways: no wrong answer.
- **Shine:** 61 pairs of photos of real cards. Ordinary cards measured at most 0.070, foils at least
  0.111 when the light had changed; the limit is 0.1. There were only three different foil cards
  among them, all Pokémon, and none was a reverse holo or a Lorcana cold foil.
- **Stray colors:** at most 0.041 on ordinary cards, in photos of 38 real ones and in images of 338
  Pokémon cards that also exist as reverse holo; at most 0.057 with hard colored shadows, a lamp or
  a reflection painted across the photos. The limit is 0.065. The one reverse holo photographed in
  direct light had 0.083. Eight others, in a binder in soft light, looked like ordinary cards.
- **Condition:** about 140 photos of real cards and backs. Untouched fronts came out as Near Mint, or
  couldn't be judged (artwork up to the edge, cards held in the hand). One card in a green sleeve was
  taken for worn in one of two photos.

## Known limits

- The light hasn't blinked or shone on a real card yet. Its limits are the likeliest thing to need
  adjusting.
- Cards in sleeves can't be judged reliably, neither shine nor wear.
