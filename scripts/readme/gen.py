"""The README in the languages CipCit's translations cover.

    python3 scripts/readme/gen.py

Renders docs/README.<code>.md for every lang_<code>.py beside this file.
The frame - the header, the credit, the language line - lives here once;
each lang_*.py holds one language's words for it. The English README and
docs/README.id.md are this fork's own, written by hand: neither is rendered.
CipCit is based on Concat by Jareer Abdullah, AGPL-3.0, and these
translations are upstream's, with the parts that only concern the upstream
project (its sponsors, website, chat, charts and legal contact) left out.
"""
import glob, importlib.util, os
HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
LANGS = {}
for f in sorted(glob.glob(os.path.join(HERE, "lang_*.py"))):
    spec = importlib.util.spec_from_file_location(os.path.basename(f)[:-3], f)
    m = importlib.util.module_from_spec(spec); spec.loader.exec_module(m)
    LANGS[m.CODE] = m.L

# The order of the language line, after English. It lists the same languages
# the app ships (src/crates/concat/locales), one README for each.
ORDER = ["de","es","fr","it","nl","pl","pt-BR","ru","uk","tr","az","hr","id","vi","th","ja","ko","zh-Hans","zh-TW","ar","he","fa","hi","ur","bn"]

def language_line(current):
    parts = []
    for code in ["en"] + ORDER:
        if code == "en":
            name, flag = "English", "🇬🇧"
            link = "README.md" if current == "en" else "../README.md"
        else:
            if code not in LANGS: continue
            name, flag = LANGS[code]["name"], LANGS[code]["flag"]
            link = f"docs/README.{code}.md" if current == "en" else f"README.{code}.md"
        label = f"{flag} {name}"
        parts.append(f"**{label}**" if code == current else f"[{label}]({link})")
    return " · ".join(parts)

FORK = "https://github.com/Ddos-spec/Concat-Unofficial"
# Written by hand, so the frame never overwrites it.
HAND_WRITTEN = {"id"}

HEAD = """<p align="center">
  <img src="../assets/icons/cipcit_logo_512.png" alt="CipCit" width="100" />
</p>

<h1 align="center">CipCit</h1>
<h3 align="center">{tagline}</h3>
<p align="center"><strong>CipCit is based on Concat by Jareer Abdullah, AGPL-3.0</strong></p>

{languages}

{note}## {about_h}

{about1}

{about2}

**{good_for}** {good_for_list}

**{machines}** {machines_text}

## {highlights_h}

{highlights}

## {download_h}

**[GitHub Releases]({fork}/releases)** {releases_text}

{beta}

**{platforms}**

- ✅ **Windows** · {win}
- ✅ **macOS** · {mac}
- ✅ **Linux** · {linux}
- ✅ **Android** · {android}
- ✅ **iOS / iPadOS** · {ios}

{legend}

---

CipCit is based on [Concat](https://github.com/jub0t/Concat) by Jareer Abdullah, [AGPL-3.0](../LICENSE).
"""

def render(code):
    L = LANGS[code]
    highlights = "\n".join(f"- {h}" for h in L["highlights"])
    note = f"> {L['note']}\n\n"
    return HEAD.format(languages=language_line(code), fork=FORK, note=note, highlights=highlights, **{k: v for k, v in L.items() if k not in ("highlights", "note")})

if __name__ == "__main__":
    os.makedirs(os.path.join(ROOT, "docs"), exist_ok=True)
    assert set(ORDER) == set(LANGS), f"ORDER and lang_*.py disagree: {sorted(set(ORDER) ^ set(LANGS))}"
    for code in LANGS:
        if code in HAND_WRITTEN:
            continue
        out = os.path.join(ROOT, "docs", f"README.{code}.md")
        text = render(code)
        open(out, "w", encoding="utf-8", newline="\n").write(text)
        print("wrote", out, len(text))
