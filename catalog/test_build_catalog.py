"""Tests for the daily card file. Run: python3 -m unittest discover -s catalog"""

import gzip
import hashlib
import json
import tempfile
import unittest
from pathlib import Path

import build_catalog as bc


def product(pid, name, **ext):
    """A product shaped like the ones TCGCSV returns."""
    return {
        "productId": pid,
        "name": name,
        "cleanName": name,
        "extendedData": [{"name": k, "displayName": k, "value": v} for k, v in ext.items()],
    }


def price(pid, finish, market=None, low=None):
    return {
        "productId": pid, "lowPrice": low, "midPrice": None, "highPrice": None,
        "marketPrice": market, "directLowPrice": None, "subTypeName": finish,
    }


def group(gid, name, code, published="2024-09-27T00:00:00", supplemental=False):
    return {"groupId": gid, "name": name, "abbreviation": code,
            "publishedOn": published, "isSupplemental": supplemental}


class FakeSite:
    """Stands in for tcgcsv.com, serving one small set per game."""

    def __init__(self):
        self.updated = "2026-12-21T20:04:11+0000"
        self.calls = []
        self.pages = {
            "1/groups": [
                group(23550, "Duskmourn: House of Horror", "DSK"),
                group(23749, "Art Series: Duskmourn: House of Horror", "ASDSK", supplemental=True),
                group(97, "Revised Edition", "3ED", "1994-04-04T00:00:00"),
            ],
            "1/23550/products": [
                product(557240, "Duskmourn: House of Horror - Play Booster Pack",
                        OracleText="Contains 14 cards", UPC="195166256849"),
                product(557258, "Plains (0272) - Full Art", Rarity="L", Number="272",
                        SubType="Basic Land \u2014 Plains"),
                product(562742, "Come Back Wrong (0086)", Rarity="R", Number="86", SubType="Sorcery"),
                product(557266, "Come Back Wrong (Showcase)", Rarity="R", Number="309", SubType="Sorcery"),
                product(575044, "Dollmaker's Shop // Porcelain Gallery", Rarity="M", Number="4",
                        SubType="Enchantment \u2014 Room"),
                product(600001, "Glimmer Token", Rarity="T", Number="1", SubType="Token Creature"),
            ],
            "1/23550/prices": [
                price(557240, "Normal", 4.2, 3.9),
                price(557258, "Normal", 0.13, 0.05), price(557258, "Foil", 1.10, 0.9),
                price(562742, "Normal", 0.35, 0.2),
                price(557266, "Normal", None, 0.44),
                price(575044, "Normal", None, None), price(575044, "Foil", 12.345, 9),
                price(600001, "Normal", 0.05, 0.02),
            ],
            "1/23749/products": [product(700001, "Plains Art Card", Rarity="C", Number="1", SubType="Card")],
            "1/23749/prices": [],
            "1/97/products": [product(1340, "Lightning Bolt", Rarity="C", SubType="Instant")],
            "1/97/prices": [price(1340, "Normal", 1.5, 1.0)],
            "3/groups": [group(22873, "SV01: Scarlet & Violet Base Set", "SV01", "2023-03-31T00:00:00")],
            "3/22873/products": [
                product(476452, "Scarlet & Violet Booster Box", CardText="36 packs", UPC="0820650863240"),
                product(488071, "Miraidon ex - 081/198", Number="081/198", Rarity="Double Rare"),
                product(488072, "Professor's Research [Professor Sada] - 189/198",
                        Number="189/198", Rarity="Common"),
            ],
            "3/22873/prices": [
                price(488071, "Holofoil", 3.21, 2.5),
                price(488072, "Normal", 0.1, 0.05), price(488072, "Reverse Holofoil", 0.4, 0.2),
            ],
            "71/groups": [group(22937, "The First Chapter", "1", "2023-08-18T00:00:00")],
            "71/22937/products": [
                product(485360, "Scar - Mastermind", Number="158/204", Rarity="Rare"),
                product(510148, "Elsa - Spirit of Winter (Enchanted)", Number="207/204", Rarity="Enchanted"),
            ],
            "71/22937/prices": [
                price(485360, "Normal", 0.13, 0.04), price(485360, "Cold Foil", 0.76, 0.62),
                price(510148, "Holofoil", 92.68, 83.69),
            ],
        }

    def get_text(self, path):
        self.calls.append(path)
        assert path == "last-updated.txt"
        return self.updated + "\n"

    def get_results(self, path):
        self.calls.append(path)
        if path not in self.pages:
            raise bc.FetchError(path)
        return self.pages[path]


class CleanNames(unittest.TestCase):
    def check(self, game, raw, display, variant="", aliases=()):
        self.assertEqual(bc.clean_name(game, raw), (display, variant, list(aliases)), raw)

    def test_magic_treatments_become_the_variant(self):
        self.check("mtg", "Plains (0272) - Full Art", "Plains", "Full Art")
        self.check("mtg", "The Wandering Rescuer (Showcase) (Textured Foil)",
                   "The Wandering Rescuer", "Showcase, Textured Foil")

    def test_magic_collector_number_in_brackets_is_not_a_variant(self):
        self.check("mtg", "Come Back Wrong (0086)", "Come Back Wrong")

    def test_magic_two_part_names_can_be_found_by_either_half(self):
        self.check("mtg", "Dollmaker's Shop // Porcelain Gallery (Borderless)",
                   "Dollmaker's Shop // Porcelain Gallery", "Borderless",
                   ["Dollmaker's Shop", "Porcelain Gallery"])

    def test_pokemon_number_suffix_is_dropped(self):
        self.check("pkm", "Lechonk - 155/198", "Lechonk")
        self.check("pkm", "Pikachu - SWSH020", "Pikachu")

    def test_pokemon_letter_numbers_are_numbers_too(self):
        self.check("pkm", "Unown - A/28", "Unown")
        self.check("pkm", "Unown - !/28", "Unown")

    def test_pokemon_square_bracket_note_is_the_variant(self):
        self.check("pkm", "Professor's Research [Professor Sada] - 189/198",
                   "Professor's Research", "Professor Sada")

    def test_pokemon_logo_words_can_be_missing(self):
        # "ex", "VMAX" and the Mega "M" are drawn as logos, so text recognition often skips them.
        self.check("pkm", "Miraidon ex - 081/198", "Miraidon ex", "", ["Miraidon"])
        self.check("pkm", "Mew VMAX", "Mew VMAX", "", ["Mew"])
        self.check("pkm", "Mewtwo-GX", "Mewtwo-GX", "", ["Mewtwo"])
        self.check("pkm", "M Charizard EX (Secret)", "M Charizard EX", "Secret",
                   ["M Charizard", "Charizard EX", "Charizard"])

    def test_pokemon_gender_letter_is_a_symbol_on_the_card(self):
        self.check("pkm", "Nidoran F", "Nidoran F", "", ["Nidoran"])

    def test_pokemon_single_letter_trainer_survives(self):
        self.check("pkm", "N - 92/98", "N")

    def test_lorcana_keeps_its_two_part_name(self):
        self.check("lor", "Elsa - Spirit of Winter (Enchanted)", "Elsa - Spirit of Winter", "Enchanted",
                   ["Elsa", "Spirit of Winter"])
        self.check("lor", "Be Prepared", "Be Prepared")


class Prices(unittest.TestCase):
    def test_market_price_in_cents(self):
        self.assertEqual(bc.cents(price(1, "Normal", 0.13, 0.05)), 13)

    def test_low_price_when_nothing_sold_recently(self):
        self.assertEqual(bc.cents(price(1, "Normal", None, 0.05)), 5)

    def test_no_price_is_none_not_zero(self):
        self.assertIsNone(bc.cents(price(1, "Normal", None, None)))

    def test_rounds_half_up(self):
        self.assertEqual(bc.cents(price(1, "Normal", 1002.745)), 100275)
        self.assertEqual(bc.cents(price(1, "Normal", 0.125)), 13)


class Building(unittest.TestCase):
    def setUp(self):
        self.site = FakeSite()
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.out = Path(self.tmp.name) / "out"

    def run_build(self, previous=None):
        return bc.run(self.site, self.out, previous=previous, now="2026-12-21T21:20:00Z", minimum={})

    def lines(self):
        text = gzip.decompress((self.out / "catalog.tsv.gz").read_bytes()).decode("utf-8")
        self.assertTrue(text.endswith("\n"))
        return [line.split("\t") for line in text.splitlines()]

    def test_file_format(self):
        self.assertTrue(self.run_build())
        rows = self.lines()
        self.assertEqual(rows[0], ["V", "1", "2026-12-21T21:20:00Z", "2026-12-21T20:04:11+0000"])
        self.assertEqual(rows[-1], ["E", "9"])
        finishes = {r[1]: r[2] for r in rows if r[0] == "F"}
        sets = {r[1]: r[2:] for r in rows if r[0] == "S"}
        names = {r[1]: r[2:] for r in rows if r[0] == "N"}
        cards = {r[1]: r for r in rows if r[0] == "P"}
        self.assertIn(["mtg", "DSK", "Duskmourn: House of Horror", "2024-09-27", ""], sets.values())

        plains = cards["557258"]
        self.assertEqual(names[plains[2]], ["mtg", "Plains"])
        self.assertEqual(sets[plains[3]][1], "DSK")
        self.assertEqual(plains[4:7], ["272", "L", "Full Art"])
        got = {finishes[p.split(":")[0]]: p.split(":")[1] for p in plains[7].split(";")}
        self.assertEqual(got, {"Normal": "13", "Foil": "110"})

    def test_same_name_is_stored_once(self):
        self.run_build()
        rows = self.lines()
        cards = {r[1]: r for r in rows if r[0] == "P"}
        self.assertEqual(cards["562742"][2], cards["557266"][2])

    def test_unknown_price_is_blank(self):
        self.run_build()
        cards = {r[1]: r for r in self.lines() if r[0] == "P"}
        self.assertRegex(cards["575044"][7], r"^\d+:;\d+:1235$")

    def test_sealed_tokens_and_art_cards_are_left_out(self):
        self.run_build()
        ids = {r[1] for r in self.lines() if r[0] == "P"}
        self.assertEqual(ids, {"557258", "562742", "557266", "575044", "1340",
                               "488071", "488072", "485360", "510148"})

    def test_old_magic_card_without_a_number_is_kept(self):
        self.run_build()
        cards = {r[1]: r for r in self.lines() if r[0] == "P"}
        self.assertEqual(cards["1340"][4], "")

    def test_art_series_is_not_even_downloaded(self):
        self.run_build()
        self.assertNotIn("1/23749/products", self.site.calls)

    def test_manifest_matches_the_file(self):
        self.run_build()
        data = (self.out / "catalog.tsv.gz").read_bytes()
        manifest = json.loads((self.out / "catalog.json").read_text())
        self.assertEqual(manifest["format"], 1)
        self.assertEqual(manifest["bytes"], len(data))
        self.assertEqual(manifest["sha256"], hashlib.sha256(data).hexdigest())
        self.assertEqual(manifest["source"], "2026-12-21T20:04:11+0000")
        self.assertEqual(manifest["cards"], {"mtg": 5, "pkm": 2, "lor": 2})

    def test_tabs_and_line_breaks_in_names_cannot_break_the_file(self):
        self.site.pages["71/22937/products"].append(
            product(999, "Odd\tName\nHere", Number="1/204", Rarity="Rare"))
        self.run_build()
        names = [r for r in self.lines() if r[0] == "N"]
        self.assertIn(["Odd Name Here"], [r[3:] for r in names])


class Refusing(unittest.TestCase):
    """A bad day at the source must never replace a good file."""

    def setUp(self):
        self.site = FakeSite()
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.out = Path(self.tmp.name) / "out"

    def run_build(self, previous=None, minimum=None):
        return bc.run(self.site, self.out, previous=previous, now="2026-12-21T21:20:00Z",
                      minimum=minimum or {})

    def test_one_failed_page_stops_the_build(self):
        del self.site.pages["3/22873/prices"]
        with self.assertRaises(bc.FetchError):
            self.run_build()
        self.assertFalse((self.out / "catalog.tsv.gz").exists())

    def test_sudden_drop_in_cards_stops_the_build(self):
        with self.assertRaises(bc.SuspiciousData):
            self.run_build(previous={"source": "older", "cards": {"mtg": 11, "pkm": 2, "lor": 2}})
        self.assertFalse((self.out / "catalog.tsv.gz").exists())

    def test_first_build_must_have_a_believable_number_of_cards(self):
        with self.assertRaises(bc.SuspiciousData):
            self.run_build(minimum={"mtg": 50000})

    def test_nothing_to_do_when_the_source_has_not_changed(self):
        done = self.run_build(previous={"source": self.site.updated, "cards": {}})
        self.assertFalse(done)
        self.assertEqual(self.site.calls, ["last-updated.txt"])


if __name__ == "__main__":
    unittest.main()
