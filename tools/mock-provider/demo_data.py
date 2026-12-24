"""The fully invented demo catalogue. Every title, person, channel and plot is made up so that
screenshots taken against `server.py --demo` are safe to publish."""

import json

# (title, year, certification, tmdb genre ids, vote average, plot)
MOVIES = [
    ("The Lighthouse Ledger", 2026, "PG-13", [9648, 53], 7.9, "A harbour accountant finds a second set of books that records ships which never docked."),
    ("Ninth Meridian", 2026, "PG-13", [878, 12], 8.2, "A survey crew discovers their maps are redrawing themselves one degree further north each night."),
    ("Paper Orchard", 2025, "PG", [18], 7.6, "Two estranged sisters inherit a printing works and an orchard, and only enough money to save one."),
    ("Copper Season", 2026, "PG-13", [80, 18], 7.4, "The quietest wire thief in the valley takes one last job during the hottest week on record."),
    ("Small Hours Radio", 2025, "PG", [35, 10402], 7.8, "An overnight presenter with nine listeners decides to find out who they all are."),
    ("Vantablue", 2026, "R", [53, 878], 7.2, "A paint chemist's new pigment keeps turning up at places she has never been."),
    ("The Understudy of Kestrel Street", 2024, "PG", [35, 18], 7.1, "A stand-in learns every part in the building and finally gets to choose one."),
    ("Harbourline", 2026, "PG-13", [28, 53], 6.9, "The last night ferry has six passengers, one locked case and no captain."),
    ("Salt Arithmetic", 2023, "PG-13", [18, 36], 8.0, "A schoolteacher counts the cost of a town that was paid to forget its own flood."),
    ("Glasshouse Protocol", 2026, "PG-13", [878, 53], 7.5, "Botanists sealed in a dome for a year begin receiving letters postmarked inside."),
    ("Field Recordings", 2025, "G", [99, 10402], 8.4, "A portrait of the people who archive the sounds of places before they disappear."),
    ("Low Tide Heist", 2024, "PG-13", [80, 35], 7.0, "A retired crew has forty one minutes of exposed seabed to empty a drowned vault."),
    ("Ember and the Quiet Fox", 2026, "G", [16, 10751], 8.1, "A lantern maker's daughter follows a silent fox to where the evening light is kept."),
    ("Marigold Station", 2025, "PG", [10749, 18], 7.3, "Every month two commuters miss the same train, and only one of them does it by accident."),
    ("The Cartographer's Wife", 2023, "PG-13", [36, 18], 7.7, "She drew the coastline. Her husband signed it. Thirty years later she wants it back."),
    ("Static Bloom", 2026, "R", [27, 9648], 6.8, "The garden on the relay station roof only flowers when the signal drops."),
    ("Foxglove Gambit", 2025, "PG-13", [53, 80], 7.6, "A chess hustler is hired to lose, convincingly, to exactly the right person."),
    ("Long Way to Ambry", 2024, "PG", [12, 35], 7.2, "A borrowed van, a grandfather's atlas and a town that may have been a typo."),
    ("Night Shift Botanica", 2026, "PG", [14, 35], 7.4, "The hospital florist discovers that certain bouquets are keeping certain patients awake."),
    ("Iron Weather", 2023, "PG-13", [28, 878], 6.7, "Storm engineers race a front they built themselves."),
    ("A Theory of Lanterns", 2025, "PG", [10749, 14], 7.9, "In a city where lamps remember faces, a lamplighter tries to be forgotten."),
    ("Quarry Sunday", 2024, "PG-13", [18, 9648], 7.0, "One swim, four friends and three versions of the afternoon."),
    ("Tin Comet", 2026, "G", [16, 878], 7.8, "A scrapyard robot builds a comet so the night sky will have something to wait for."),
    ("The Seventh Platform", 2025, "PG-13", [9648, 53], 7.3, "A station with six platforms announces arrivals at a seventh."),
    ("Plain Sight Club", 2024, "PG", [35, 80], 6.9, "Amateur sleuths solve crimes nobody has reported yet."),
    ("Winter Index", 2023, "PG-13", [18], 8.3, "A librarian catalogues the last winter her mother can remember."),
]

SERIES = [
    ("Signal House", 2026, "TV-14", [18, 9648], 8.5, "Three generations run a relay station that has started answering back."),
    ("The Allotment Murders", 2025, "TV-PG", [80, 35], 7.9, "Prize marrows, petty feuds and a body under the compost."),
    ("Northbound", 2024, "TV-14", [18, 10759], 8.1, "A freight crew crosses a country that keeps changing the rules at every border."),
    ("Cold Type", 2026, "TV-14", [80, 18], 8.0, "A small-town newspaper typesetter spots confessions hidden in the classifieds."),
    ("Orbit Kitchen", 2025, "TV-PG", [35, 10765], 7.6, "The only restaurant in low orbit has one table and a very long waiting list."),
    ("Tidewater", 2023, "TV-MA", [18, 80], 8.2, "A salvage family's secrets surface with the spring tides."),
    ("Mapmakers", 2026, "TV-G", [16, 10762], 8.0, "Two children and a goose chart the parts of town adults stopped noticing."),
    ("Room Tone", 2024, "TV-14", [9648, 18], 7.7, "A sound editor hears a conversation in the silence between takes."),
    ("The Brass Quarter", 2025, "TV-14", [80, 10759], 7.5, "Instrument repairers moonlight as the city's most discreet locksmiths."),
    ("Second Harvest", 2023, "TV-PG", [18, 10751], 7.4, "A failing farm reopens as the valley's only night market."),
]

PEOPLE = [
    "Ada Fenwick", "Tomas Reyk", "Imogen Vale", "Dashiell Okoro", "Mira Castellane", "Jonah Petrie",
    "Lena Marchetti", "Ravi Sunder", "Cleo Ashdown", "Matthias Orr", "Noor Halabi", "Elliot Brandt",
]

# (channel name, category, programme titles)
CHANNELS = [
    ("Meridian One", "Entertainment", ["The Late Table", "House Rules", "Quiz of the Century"]),
    ("Meridian Two", "Entertainment", ["Studio Nine", "Weekend Edition", "Open Mic"]),
    ("Kestrel News", "News", ["Morning Dispatch", "The Midday Report", "World at Nine"]),
    ("Harbour 24", "News", ["Rolling Coverage", "Market Watch", "The Long Read"]),
    ("Arena Field", "Sports", ["Matchday Live", "Full Time", "The Touchline"]),
    ("Arena Court", "Sports", ["Centre Court Replay", "Fast Break", "Court Report"]),
    ("Velodrome", "Sports", ["Stage Highlights", "Pit Lane", "Tempo"]),
    ("Lantern Kids", "Kids", ["Mapmakers", "Fox and Lantern", "Tin Comet Tales"]),
    ("Acorn Club", "Kids", ["Puddle Lab", "The Sock Parliament", "Snail Post"]),
    ("Cinema Nocturne", "Movies", ["Salt Arithmetic", "Winter Index", "Paper Orchard"]),
    ("Cinema Matinee", "Movies", ["Low Tide Heist", "Marigold Station", "Long Way to Ambry"]),
    ("Atlas Wild", "Documentary", ["Estuary", "The High Desert", "Night Migrations"]),
    ("Foundry", "Documentary", ["How It Holds", "Bridges", "The Type Foundry"]),
    ("Low Frequency", "Music", ["Field Sessions", "Vinyl Hour", "After Midnight"]),
    ("Chorus", "Music", ["Live from the Hall", "New Arrivals", "The Countdown"]),
    ("Copper Kitchen", "Lifestyle", ["Bread at Dawn", "Market Table", "Preserve"]),
    ("Glasshouse", "Lifestyle", ["The Allotment Year", "Small Spaces", "Cuttings"]),
    ("Northern Line", "Entertainment", ["Night Freight", "Signal Failure", "Terminus"]),
]

BACKDROP_BASE = 90000000


def movie_art(i):
    return "m%02d" % (i % len(MOVIES))


def series_art(i):
    return "s%02d" % (i % len(SERIES))


def channel_art(i):
    return "c%02d" % (i % len(CHANNELS))


def art_spec():
    """Input for art/gen_art.swift."""
    return {
        "posters": [{"id": movie_art(i), "title": m[0], "year": m[1]} for i, m in enumerate(MOVIES)]
        + [{"id": series_art(i), "title": s[0], "year": s[1]} for i, s in enumerate(SERIES)],
        "logos": [{"id": channel_art(i), "title": c[0]} for i, c in enumerate(CHANNELS)],
    }


if __name__ == "__main__":
    print(json.dumps(art_spec()))
