#!/usr/bin/env python3
"""Builds the daily card and price file that the Card Scanner app downloads.

Card list and TCGplayer prices come from TCGCSV (https://tcgcsv.com), which asks
that applications sync once a day into their own copy. This script is that sync:
GitHub runs it daily (.github/workflows/card-data.yml) and the app only ever
downloads the finished file.

    python3 catalog/build_catalog.py --out out [--previous previous.json]

Output, in the --out folder:
    catalog.tsv.gz   every card with its prices (format: see write_catalog)
    catalog.json     date, size and checksum of that file
"""

from __future__ import annotations

import argparse
import gzip
import hashlib
import io
import json
import os
import re
import sys
import time
import urllib.error
import urllib.request
from dataclasses import dataclass, field
from datetime import datetime, timezone
from decimal import ROUND_HALF_UP, Decimal
from pathlib import Path

FORMAT = 1
SITE = "https://tcgcsv.com/"

# Our game code -> TCGCSV category number. Adding a game starts here; the app
# also needs to know how that game prints its numbers (core/CardReader.kt).
GAMES = {"mtg": 1, "pkm": 3, "lor": 71}

# Fewer cards than this means something went wrong at the source.
MINIMUM_CARDS = {"mtg": 60_000, "pkm": 15_000, "lor": 1_500}


class FetchError(Exception):
    """A page could not be downloaded."""


class SuspiciousData(Exception):
    """The download worked but the result looks wrong."""


# --- Names -------------------------------------------------------------------

_BRACKETS = re.compile(r"\s*[(\[]([^()\[\]]*)[)\]]")
_NUMBER_LIKE = re.compile(  # 0272, 125/197, SWSH020, TG12/TG30, and the lettered A/28
    r"^(#?[A-Za-z]{0,5}\s?\d+[a-z]?(\s?/\s?[A-Za-z]{0,5}\d+)?|[A-Za-z!?]{1,3}\s?/\s?\d+)$")
_POKEMON_SUFFIX = re.compile(r"[\s-]+(ex|EX|GX|V|VMAX|VSTAR|V-UNION|LV\.X|BREAK|Prime|LEGEND|Star)$")
_POKEMON_PREFIX = re.compile(r"^(M|Mega)\s+")


def _tidy(text) -> str:
    return " ".join(str(text or "").split())


def clean_name(game: str, raw: str) -> tuple[str, str, list[str]]:
    """Splits a TCGplayer product name into what the card itself says.

    Returns (name printed on the card, version such as "Showcase", other names the
    card could be recognized by).
    """
    raw = _tidy(raw)
    notes = [_tidy(n) for n in _BRACKETS.findall(raw)]
    name = _tidy(_BRACKETS.sub("", raw))

    if game != "lor":  # Lorcana names really do contain " - "
        name, *tails = [part.strip() for part in name.split(" - ")]
        notes += tails
    variant = ", ".join(n for n in notes if n and not _NUMBER_LIKE.match(n))

    aliases: list[str] = []
    if game == "mtg" and " // " in name:
        aliases = [half.strip() for half in name.split(" // ")]
    elif game == "lor" and " - " in name:
        aliases = [half.strip() for half in name.split(" - ", 1)]
    elif game == "pkm":
        # These words are drawn as logos, or a symbol, and are often not recognized as text.
        plain = _POKEMON_SUFFIX.sub("", name)
        aliases = [plain, _POKEMON_PREFIX.sub("", name), _POKEMON_PREFIX.sub("", plain)]
        if name in ("Nidoran F", "Nidoran M"):
            aliases = ["Nidoran"]
    unique = []
    for alias in aliases:
        if alias and alias != name and alias not in unique:
            unique.append(alias)
    return name, variant, unique


# --- Prices ------------------------------------------------------------------


def cents(price: dict) -> int | None:
    """Market price, or the lowest listing when nothing has sold recently."""
    value = price.get("marketPrice")
    if value is None:
        value = price.get("lowPrice")
    if value is None:
        return None
    return int((Decimal(str(value)) * 100).quantize(Decimal(1), rounding=ROUND_HALF_UP))


# --- Building ----------------------------------------------------------------


@dataclass
class CardFile:
    built: str
    source: str
    finishes: dict[str, int] = field(default_factory=dict)
    sets: list[tuple] = field(default_factory=list)
    names: dict[tuple[str, str], int] = field(default_factory=dict)
    aliases: list[list[str]] = field(default_factory=list)
    cards: list[tuple] = field(default_factory=list)
    counts: dict[str, int] = field(default_factory=dict)

    def finish_index(self, finish: str) -> int:
        return self.finishes.setdefault(finish, len(self.finishes))

    def name_index(self, game: str, name: str, aliases: list[str]) -> int:
        index = self.names.setdefault((game, name), len(self.names))
        if index == len(self.aliases):
            self.aliases.append([])
        for alias in aliases:
            if alias not in self.aliases[index]:
                self.aliases[index].append(alias)
        return index


def _wanted_group(game: str, group: dict) -> bool:
    name = _tidy(group.get("name"))
    return not (game == "mtg" and (name.startswith("Art Series") or "Oversize" in name))


def _is_single_card(game: str, name: str, details: dict) -> bool:
    if game != "mtg":
        return bool(details.get("Number"))
    # Magic printed no collector numbers before 1998, so those cards have none here either.
    if not (details.get("Number") or details.get("SubType")):
        return False
    kind = details.get("SubType", "")
    is_token = details.get("Rarity") == "T" or " Token" in name or kind.startswith(("Token", "Emblem"))
    return not is_token


def build(site, source: str, now: str) -> CardFile:
    out = CardFile(built=now, source=source)
    for game, category in GAMES.items():
        out.counts[game] = 0
        for group in site.get_results(f"{category}/groups"):
            if not _wanted_group(game, group):
                continue
            group_id = group["groupId"]
            products = site.get_results(f"{category}/{group_id}/products")
            prices: dict[int, list[tuple[int, int | None]]] = {}
            for price in site.get_results(f"{category}/{group_id}/prices"):
                finish = out.finish_index(_tidy(price.get("subTypeName")) or "Normal")
                prices.setdefault(price["productId"], []).append((finish, cents(price)))

            set_index = len(out.sets)
            out.sets.append((
                game, _tidy(group.get("abbreviation")), _tidy(group.get("name")),
                str(group.get("publishedOn") or "")[:10], "s" if group.get("isSupplemental") else "",
            ))
            for product in products:
                details = {_tidy(d.get("name")): _tidy(d.get("value"))
                           for d in product.get("extendedData") or []}
                raw = _tidy(product.get("name"))
                if not _is_single_card(game, raw, details):
                    continue
                name, variant, aliases = clean_name(game, raw)
                if not name:
                    continue
                out.cards.append((
                    product["productId"], out.name_index(game, name, aliases), set_index,
                    details.get("Number", ""), details.get("Rarity", ""), variant,
                    prices.get(product["productId"], []),
                ))
                out.counts[game] += 1
    return out


def check(cards: CardFile, previous: dict | None, minimum: dict[str, int]) -> None:
    before = (previous or {}).get("cards", {})
    for game, count in cards.counts.items():
        if count < minimum.get(game, 0):
            raise SuspiciousData(f"{game}: only {count} cards")
        if count < before.get(game, 0) / 2:
            raise SuspiciousData(f"{game}: {count} cards, down from {before[game]}")


def write_catalog(cards: CardFile, out_dir: Path) -> dict:
    """Writes the card file and its manifest, and returns the manifest.

    One record per line, fields separated by tabs, in this order:
        V  format  built  source                  when this was made, and from which TCGCSV update
        F  index  finish                          "Normal", "Foil", "Reverse Holofoil", ...
        S  index  game  code  name  date  flag    a set; code is what is printed on the card
        N  index  game  name  [alias ...]         a card name
        P  id  name  set  number  rarity  version  finish:cents;...    one printing (id = TCGplayer product)
        E  count                                  number of P lines, to catch cut-off files
    """
    text = io.StringIO(newline="\n")

    def line(*fields):
        text.write("\t".join(str(f) for f in fields) + "\n")

    line("V", FORMAT, cards.built, cards.source)
    for finish, index in cards.finishes.items():
        line("F", index, finish)
    for index, card_set in enumerate(cards.sets):
        line("S", index, *card_set)
    for (game, name), index in cards.names.items():
        line("N", index, game, name, *cards.aliases[index])
    for card_id, name, card_set, number, rarity, variant, prices in cards.cards:
        priced = ";".join(f"{finish}:{'' if value is None else value}" for finish, value in prices)
        line("P", card_id, name, card_set, number, rarity, variant, priced)
    line("E", len(cards.cards))

    data = gzip.compress(text.getvalue().encode("utf-8"), compresslevel=9, mtime=0)
    manifest = {
        "format": FORMAT, "built": cards.built, "source": cards.source,
        "sha256": hashlib.sha256(data).hexdigest(), "bytes": len(data), "cards": cards.counts,
    }
    out_dir.mkdir(parents=True, exist_ok=True)
    for name, content in (("catalog.tsv.gz", data),
                          ("catalog.json", json.dumps(manifest, indent=1).encode())):
        partial = out_dir / (name + ".part")
        partial.write_bytes(content)
        partial.replace(out_dir / name)
    return manifest


def run(site, out_dir: Path, previous: dict | None, now: str, minimum: dict[str, int]) -> bool:
    """Returns False when TCGCSV has not updated since the previous build."""
    source = site.get_text("last-updated.txt").strip()
    if previous and previous.get("source") == source:
        return False
    cards = build(site, source, now)
    check(cards, previous, minimum)
    write_catalog(cards, out_dir)
    return True


# --- Downloading -------------------------------------------------------------


class Tcgcsv:
    """Polite reader for tcgcsv.com: named, paced, and patient."""

    PAUSE = 0.12  # seconds between requests; they ask for at least 0.1
    RETRY_AFTER = (5, 30, 120)

    def __init__(self, user_agent: str):
        self.user_agent = user_agent
        self.requests = 0

    def _get(self, url: str) -> bytes:
        for wait in (*self.RETRY_AFTER, None):
            time.sleep(self.PAUSE)
            self.requests += 1
            request = urllib.request.Request(
                url, headers={"User-Agent": self.user_agent, "Accept-Encoding": "gzip"})
            try:
                with urllib.request.urlopen(request, timeout=60) as response:
                    body = response.read()
                    if response.headers.get("Content-Encoding") == "gzip":
                        body = gzip.decompress(body)
                    return body
            except (urllib.error.URLError, TimeoutError, OSError, EOFError) as problem:
                if wait is None:
                    raise FetchError(f"{url}: {problem}") from problem
                print(f"  {url}: {problem}; trying again in {wait}s", file=sys.stderr)
                time.sleep(wait)
        raise AssertionError("unreachable")

    def get_text(self, path: str) -> str:
        return self._get(SITE + path).decode("utf-8")

    def get_results(self, path: str) -> list[dict]:
        url = f"{SITE}tcgplayer/{path}"
        try:
            page = json.loads(self._get(url))
        except ValueError as problem:
            raise FetchError(f"{url}: not valid JSON") from problem
        if not page.get("success", True) or not isinstance(page.get("results"), list):
            raise FetchError(f"{url}: {page.get('errors')}")
        return page["results"]


def main() -> None:
    options = argparse.ArgumentParser(description="Build the daily card and price file.")
    options.add_argument("--out", type=Path, default=Path("out"))
    options.add_argument("--previous", type=Path, help="catalog.json from the last build")
    args = options.parse_args()

    previous = None
    if args.previous and args.previous.exists():
        previous = json.loads(args.previous.read_text())
    home = os.environ.get("GITHUB_REPOSITORY", "card-scanner")
    site = Tcgcsv(f"CardScannerCatalog/1.0 (+https://github.com/{home})")
    now = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")

    changed = run(site, args.out, previous, now, MINIMUM_CARDS)
    if changed:
        print((args.out / "catalog.json").read_text())
    else:
        print("TCGCSV has not updated since the last build; nothing to do.")
    print(f"{site.requests} requests")
    if "GITHUB_OUTPUT" in os.environ:
        with open(os.environ["GITHUB_OUTPUT"], "a") as output:
            output.write(f"changed={'true' if changed else 'false'}\n")


if __name__ == "__main__":
    main()
