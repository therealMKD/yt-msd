r"""The name the renamer writes: `clean_youtube_title`, and the quotes it has to survive.

Nothing in the gate covered this function, which is how a folder of downloads ended up wearing
quotation marks. `Brandon Heath - ＂See Me Through It＂` and `Brandon Heath - See Me Through It` were
the same recording, because yt-dlp replaces a character a Windows filename cannot hold with a
fullwidth lookalike that reads the same on screen - `"` becomes `＂` (U+FF02) - and every quote rule
in the cleaner is a rule about a quote the cleaner can see. A quote it cannot see is a quote the
listener ends up wearing, in a name no rule ever touched, next to the same song spelled properly.

Recipe (AI Readme section 20, simplified): the cleaner lives wholly in `yt_msd.util.text`, so it is
imported straight from the package - no throwaway copy of the `.pyw`, no window, no Qt. The `.pyw` is
still read, once, to prove it holds no second copy of the function under test.

What is stood in for: nothing. Titles are handed in as strings and the answers compared as strings.
No file is named, downloaded, opened or written, and no ffmpeg, ffprobe or yt-dlp process starts.

    python "GUI Source Code\GUI Test Suite\probe_text.py"
"""
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))              # .../GUI Source Code/GUI Test Suite
SRC_DIR = os.path.dirname(HERE)                                # GUI Source Code, which holds yt_msd
PYW = os.path.join(SRC_DIR, "yt-msd-gui.pyw")                  # the master copy, one folder up
if SRC_DIR not in sys.path:
    sys.path.insert(0, SRC_DIR)

from yt_msd.util import text as text_mod                        # noqa: E402
from yt_msd.util.text import (channel_prefixed_stem, clean_youtube_title,   # noqa: E402
                              _sanitize_filename)

CHECKS = 0
FAILS = []


def check(label, cond, detail=""):
    global CHECKS
    CHECKS += 1
    print(f"{'ok  ' if cond else 'FAIL'} {label}" + ("" if cond else f"   [{detail}]"))
    if not cond:
        FAILS.append(label)


# The shapes a double quote arrives as, and what the cleaner has to do with every one of them: nothing
# of it survives into a filename, because a double quote is never part of a contraction. The fullwidth
# and heavy forms are folded to plain `"` first (yt_msd/util/text.py), so this list really tests that a
# lookalike is folded AND removed - a fold that left the mark behind would pass as a fold.
DOUBLE_QUOTE_SHAPES = "".join(chr(c) for c in (
    0x0022,   # "  quotation mark
    0x201c,   # “  left double quotation mark
    0x201d,   # ”  right double quotation mark
    0x201e,   # „  double low-9 quotation mark
    0x201f,   # ‟  double high-reversed-9 quotation mark
    0x00ab,   # «  left-pointing double angle quotation mark
    0x00bb,   # »  right-pointing double angle quotation mark
    0x2039,   # ‹  single left-pointing angle quotation mark
    0x203a,   # ›  single right-pointing angle quotation mark
    0x2033,   # ″  double prime
    0xff02,   # ＂  fullwidth quotation mark - what yt-dlp writes for "
    0x275d,   # ❝  heavy double comma quotation mark
    0x275e,   # ❞  heavy double comma quotation mark
    0x301d,   # 〝  reversed double prime quotation mark
    0x301e,   # 〞  double prime quotation mark
))


def _stray(shape, title="See Me Through It"):
    """The shape wrapped around a title, so a check can say which of the fifteen failed."""
    return clean_youtube_title("Brandon Heath - %s%s%s" % (shape, title, shape))


# --- TX-A: every quote shape that reaches the cleaner leaves the name it is given -------------------

check("TX-A1 no double quote survives the cleaner in whichever of its fifteen shapes it arrives in - the ordinary one, the typographic ones the function has always known, and the fullwidth ＂ that yt-dlp writes for it - because a quote this function cannot see is a quote the listener ends up wearing",
      all(_stray(ch) == "Brandon Heath - See Me Through It" for ch in DOUBLE_QUOTE_SHAPES),
      {hex(ord(ch)): _stray(ch) for ch in DOUBLE_QUOTE_SHAPES
       if _stray(ch) != "Brandon Heath - See Me Through It"})

# The names this file exists for, exactly as they came out of auto mode on 28 Dec 2026.
_REPORTED = [("Brandon Heath - ＂See Me Through It＂", "Brandon Heath - See Me Through It"),
             ("Katy Nichole - ＂God Is In This Story＂", "Katy Nichole - God Is In This Story"),
             ("Zach Williams - ＂Rescue Story＂", "Zach Williams - Rescue Story"),
             ("Katy Nichole - My God Can＂", "Katy Nichole - My God Can"),
             ("Jason Gray - ＂Place For Me’", "Jason Gray - Place For Me")]
check("TX-A2 the five names a real folder produced on the day this was reported come out clean - a quoted title, an unmatched half of a pair, and a title that was only ever quoted on one side - so the check is a listener's folder rather than an invented example",
      all(clean_youtube_title(before) == after for before, after in _REPORTED),
      {before: clean_youtube_title(before) for before, after in _REPORTED
       if clean_youtube_title(before) != after})

check("TX-A3 a title wrapped in the fullwidth lookalike is renamed to the same characters as the same title wrapped in ordinary quotes, which is the whole point of folding: two downloads of one recording cannot arrive at two filenames",
      clean_youtube_title("Katy Nichole - ＂God Is In This Story＂")
      == clean_youtube_title("Katy Nichole - “God Is In This Story”")
      == clean_youtube_title('Katy Nichole - "God Is In This Story"')
      == "Katy Nichole - God Is In This Story",
      (clean_youtube_title("Katy Nichole - ＂God Is In This Story＂"),
       clean_youtube_title("Katy Nichole - “God Is In This Story”")))

check("TX-A4 and half a pair is dealt with as well as a whole one, at either end of the name - a decoration that lost its partner to yt-dlp's rewrite, to a bracket rule, or to whoever typed the title",
      clean_youtube_title("＂God Is In This Story") == "God Is In This Story"
      and clean_youtube_title("My God Can＂") == "My God Can"
      and clean_youtube_title("＂Rescue Story＂ (Official Video)") == "Rescue Story",
      (clean_youtube_title("＂God Is In This Story"), clean_youtube_title("My God Can＂"),
       clean_youtube_title("＂Rescue Story＂ (Official Video)")))

check("TX-A5 an apostrophe in any of these shapes folds to the ASCII apostrophe rather than being removed, because that is what lets the contraction rules reach it: Don＇t - a contraction yt-dlp wrote with a fullwidth mark - is still Don't at the end of it",
      clean_youtube_title("Queen - Don＇t Stop") == "Queen - Don't Stop"
      and clean_youtube_title("Journey - Don’t Stop Believin’") == "Journey - Don't Stop Believin'",
      (clean_youtube_title("Queen - Don＇t Stop"),
       clean_youtube_title("Journey - Don’t Stop Believin’")))

check("TX-A6 the heavy comma quotes fold to the same apostrophe, so a title quoted with them is cleaned the way the same title quoted with a plain one is - the balanced quotes go and nothing floats where they were",
      clean_youtube_title("X - ❛Why❜ Me") == "X - Why Me" == clean_youtube_title("X - 'Why' Me"),
      (clean_youtube_title("X - ❛Why❜ Me"), clean_youtube_title("X - 'Why' Me")))

check("TX-A7 both sizes of guillemet go with the double quotes they are: Le Freak, and no marks of their own",
      clean_youtube_title("Chic - «Le Freak»") == "Chic - Le Freak"
      == clean_youtube_title("Chic - ‹Le Freak›"),
      (clean_youtube_title("Chic - «Le Freak»"), clean_youtube_title("Chic - ‹Le Freak›")))

check("TX-A8 a title that opened with a double and closed with a single - which is how ＂Place For Me' arrives, one half rewritten and the other left as typed - loses both halves, the stranded apostrophe going with the decoration that stranded it",
      clean_youtube_title("Jason Gray - ＂Place For Me’") == "Jason Gray - Place For Me"
      and clean_youtube_title("Bad Lip Reading - ＂Hello＇ World") == "Bad Lip Reading - Hello World",
      (clean_youtube_title("Jason Gray - ＂Place For Me’"),
       clean_youtube_title("Bad Lip Reading - ＂Hello＇ World")))

check("TX-A9 the same reading finds a stranded apostrophe inside a decorated name for what it is: ＂O' Lord＂ is a wrapped title with a stray mark on it, and it comes out as O Lord",
      clean_youtube_title("Lauren Daigle - ＂O’ Lord＂") == "Lauren Daigle - O Lord",
      clean_youtube_title("Lauren Daigle - ＂O’ Lord＂"))


# --- TX-B: what the folding must not reach ----------------------------------------------------------

check("TX-B1 a name that never carried a double quote keeps an apostrophe that ends a clipped word, because that is the title and not a decoration - Don't Stop Believin' is Journey's title with the g gone, and the rule that strips a stranded apostrophe does not run here at all",
      clean_youtube_title("Journey - Don’t Stop Believin’") == "Journey - Don't Stop Believin'"
      and clean_youtube_title("Tom Petty - I Won’t Back Down") == "Tom Petty - I Won't Back Down",
      (clean_youtube_title("Journey - Don’t Stop Believin’"),
       clean_youtube_title("Tom Petty - I Won’t Back Down")))

check("TX-B2 a contraction written with any of the apostrophe shapes keeps its apostrophe between the letters that need it, and so does the rock'n'roll spelling the mask step exists for",
      clean_youtube_title("Queen - Don＇t Stop Again") == "Queen - Don't Stop Again"
      and clean_youtube_title("Led Zeppelin - Rock’n’roll") == "Led Zeppelin - Rock'n'roll",
      (clean_youtube_title("Queen - Don＇t Stop Again"),
       clean_youtube_title("Led Zeppelin - Rock’n’roll")))

check("TX-B3 an apostrophe that clips the first letter off a word is kept even in a name that did carry a double quote, because it stands for a word - `'Round Midnight`, `'Til Doomsday` - and only a quote with a word before it and nothing after it is junk",
      clean_youtube_title("＂’Round Midnight＂") == "'Round Midnight"
      and clean_youtube_title("’Till There Was You") == "'Till There Was You",
      (clean_youtube_title("＂’Round Midnight＂"), clean_youtube_title("’Till There Was You")))

check("TX-B4 the trade that rule makes is known and kept: a floating apostrophe in a name that carried no double quote is left exactly as it arrived, because nothing else tells a stray mark apart from Believin'",
      clean_youtube_title("Lauren Daigle - O’ Lord") == "Lauren Daigle - O' Lord",
      clean_youtube_title("Lauren Daigle - O’ Lord"))

check("TX-B5 the single-quote layout the Kpop uploads use - `<artist> '<title>' <junk>`, with no ` - ` anywhere - still becomes a pair now that the quotes around the title may have arrived as ❛ ❜ and folded to the character the pattern is written in",
      clean_youtube_title("A2O Lite ‘NEON’ Official Video") == "A2O Lite - NEON"
      == clean_youtube_title("A2O Lite ❛NEON❜ Official Video"),
      (clean_youtube_title("A2O Lite ‘NEON’ Official Video"),
       clean_youtube_title("A2O Lite ❛NEON❜ Official Video")))

check("TX-B6 nothing that is not a quote is folded: a fullwidth question mark is a Japanese title's own punctuation and a corner bracket is a Korean title's own bracket, while the fullwidth colon keeps being the separator it has always been treated as",
      clean_youtube_title("日本タイトル？") == "日本タイトル？"
      and clean_youtube_title("「初雪」 SEVENTEEN") == "「初雪」 SEVENTEEN"
      and clean_youtube_title("Artist：Title") == "Artist - Title",
      (clean_youtube_title("日本タイトル？"), clean_youtube_title("「初雪」 SEVENTEEN"),
       clean_youtube_title("Artist：Title")))

check("TX-B7 and the rest of the cleaner is untouched by the folding: the bracket, feat, hashtag and three-part-name rules all still land where they always did, quotes in the name or out of it",
      clean_youtube_title("Wiz Khalifa - See You Again (feat. Wale) #hiphop")
      == "Wiz Khalifa - See You Again"
      and clean_youtube_title("A - B - C") == "A - B"
      and clean_youtube_title("Some Artist - Track＂ (Official Video)") == "Some Artist - Track",
      (clean_youtube_title("Wiz Khalifa - See You Again (feat. Wale) #hiphop"),
       clean_youtube_title("A - B - C"), clean_youtube_title("Some Artist - Track＂ (Official Video)")))


# --- TX-C: who runs this function, and where the fold sits inside it ---------------------------------

import yt_msd.audio.renamer as renamer_mod                      # noqa: E402
import yt_msd.ui.dialogs as dialogs_mod                         # noqa: E402

check("TX-C1 the module that renames files renames with this function rather than a copy of it, so a quote fixed here is fixed in the auto mode that produced the folder in the first place",
      renamer_mod.clean_youtube_title is text_mod.clean_youtube_title,
      (renamer_mod.clean_youtube_title.__module__, text_mod.clean_youtube_title.__module__))

_pyw_source = open(PYW, encoding="utf-8").read()
check("TX-C2 and there is one rule for a name in this program, held in one module: the entry point carries no second copy of the cleaner, and the window's own rename dialog reaches this module for the sanitizer and the artist/title splitter rather than writing its own",
      "def clean_youtube_title" not in _pyw_source
      and "clean_youtube_title" not in _pyw_source
      and dialogs_mod._sanitize_filename is text_mod._sanitize_filename
      and dialogs_mod._split_artist_title is text_mod._split_artist_title,
      ("def clean_youtube_title" in _pyw_source, "clean_youtube_title" in _pyw_source,
       dialogs_mod._sanitize_filename.__module__, dialogs_mod._split_artist_title.__module__))

check("TX-C3 the cleaner's other caller - the download path, which decides whether a downloaded track gains its channel as a prefix - sees the folded name too, because it asks this same function what the renamer would have written",
      channel_prefixed_stem("＂Wild Flower＂", "IVE") == "IVE - Wild Flower"
      == channel_prefixed_stem("Wild Flower", "IVE"),
      (channel_prefixed_stem("＂Wild Flower＂", "IVE"), channel_prefixed_stem("Wild Flower", "IVE")))

_src = open(os.path.join(SRC_DIR, "yt_msd", "util", "text.py"), encoding="utf-8").read()
_fold_at = _src.index("title = (title.replace('＂'")
_mask_at = _src.index("title = mask_separators_in_brackets(title)")
_remove_at = _src.index("_double_quotes = ")
check("TX-C4 the fold runs ahead of everything that reasons about quotes - the bracket masking that decides which separators to protect, and the rule that drops the double ones - because a lookalike folded after those have run is a lookalike that was never there",
      0 <= _fold_at < _mask_at < _remove_at, (_fold_at, _mask_at, _remove_at))

check("TX-C5 the pure sanitizer beside this is still a different rule with a different job - it turns a character a filename cannot hold into an underscore and knows nothing of lookalikes - so a fix to the cleaner cannot leak into the names the download path writes, or the other way about",
      _sanitize_filename('A "quoted" name.') == "A _quoted_ name"
      and _sanitize_filename("A ＂quoted＂ name.") == "A ＂quoted＂ name",
      (_sanitize_filename('A "quoted" name.'), _sanitize_filename("A ＂quoted＂ name.")))


print(f"{CHECKS - len(FAILS)} / {CHECKS} checks passed")
if FAILS:
    print("FAILED: " + "; ".join(FAILS))
    raise SystemExit(1)

