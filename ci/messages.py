#!/usr/bin/env python3
"""Message files from the bundled catalogs.

The catalogs (core/src/main/resources/translation/catalog/<lang>.properties) are the source of every default text.
This script derives the rest:

  render   writes translation/<lang>.yml, the file operators edit, from the catalog.
  history  writes translation/history/<lang>.properties: every default text a released version ever had. At load,
           an operator's value equal to one of them was never changed, so it follows the current default instead.
           Needs the release tags (git fetch --tags) and PyYAML for releases before 0.5.0.
  check    fails when the yml files differ from the catalogs or a released default is missing from the history.
"""
import re, subprocess, sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
RESOURCES = ROOT / "core/src/main/resources/translation"
LANGUAGES = ("en", "de", "es")
# Shown in the operator file; every other key still takes an override, but is not offered there.
EXCLUDED = ("startup.", "update.", "ops.policy", "ops.profile")
FIRST_CATALOG_RELEASE = (0, 5, 0)

HEADER = {
    "en": """# Connection Guard: every text players and staff see, in English.
#
# Change any text here; your own texts are kept on every update. Texts you never changed follow the
# new defaults after an update. To go back to a default, delete its line.
#
# Colours: &f white, &7 grey, &b aqua, &e yellow, &c red, &l bold. \\n starts a new line.
# Placeholders such as %NAME% or {0} are filled in by Connection Guard; a text can use the ones its default uses.
""",
    "de": """# Connection Guard: alle Texte, die Spieler und Team sehen, auf Deutsch.
#
# Ändere hier jeden Text; deine eigenen Texte bleiben bei jedem Update erhalten. Texte, die du nie
# geändert hast, folgen nach einem Update den neuen Standardtexten. Zurück zum Standard: Zeile löschen.
#
# Farben: &f weiß, &7 grau, &b türkis, &e gelb, &c rot, &l fett. \\n beginnt eine neue Zeile.
# Platzhalter wie %NAME% oder {0} füllt Connection Guard aus; ein Text kann die seines Standardtexts nutzen.
""",
    "es": """# Connection Guard: todos los textos que ven los jugadores y el equipo, en español.
#
# Cambia aquí cualquier texto; tus propios textos se conservan en cada actualización. Los textos que nunca
# cambiaste siguen los nuevos textos por defecto tras una actualización. Para volver al de defecto, borra su línea.
#
# Colores: &f blanco, &7 gris, &b turquesa, &e amarillo, &c rojo, &l negrita. \\n empieza una línea nueva.
# Marcadores como %NAME% o {0} los rellena Connection Guard; un texto puede usar los de su texto por defecto.
""",
}

SECTIONS = {
    "messages": {"en": "Kick screens and staff lines", "de": "Kick-Bildschirme und Team-Meldungen", "es": "Pantallas de expulsión y avisos al equipo"},
    "notify": {"en": "Buttons for staff and console lines", "de": "Buttons für das Team und Konsolenzeilen", "es": "Botones para el equipo y líneas de consola"},
    "reason": {"en": "Short reasons in staff lines, the console and /cg explain", "de": "Kurze Gründe in Team-Meldungen, Konsole und /cg explain", "es": "Motivos cortos en avisos, consola y /cg explain"},
    "command": {"en": "Command replies", "de": "Antworten auf Befehle", "es": "Respuestas a comandos"},
    "help": {"en": "/cg help", "de": "/cg help", "es": "/cg help"},
    "explain": {"en": "/cg explain", "de": "/cg explain", "es": "/cg explain"},
    "doctor": {"en": "/cg doctor", "de": "/cg doctor", "es": "/cg doctor"},
    "providers": {"en": "/cg providers", "de": "/cg providers", "es": "/cg providers"},
    "stats": {"en": "/cg stats", "de": "/cg stats", "es": "/cg stats"},
    "rules": {"en": "/cg allow, deny and exempt", "de": "/cg allow, deny und exempt", "es": "/cg allow, deny y exempt"},
    "cloud": {"en": "/cg cloud", "de": "/cg cloud", "es": "/cg cloud"},
    "ops": {"en": "Other commands and setup warnings", "de": "Weitere Befehle und Einrichtungshinweise", "es": "Otros comandos y avisos de configuración"},
    "time": {"en": "Dates and durations", "de": "Datum und Dauer", "es": "Fechas y duraciones"},
    "webhook": {"en": "Discord webhooks", "de": "Discord-Webhooks", "es": "Webhooks de Discord"},
}


def unescape(value):
    out, i = [], 0
    while i < len(value):
        c = value[i]
        if c == "\\" and i + 1 < len(value):
            n = value[i + 1]
            if n == "u":
                out.append(chr(int(value[i + 2:i + 6], 16))); i += 6; continue
            out.append({"n": "\n", "t": "\t", "r": "\r", "f": "\f"}.get(n, n)); i += 2; continue
        out.append(c); i += 1
    return "".join(out)


def escape(value):
    out = []
    for i, c in enumerate(value):
        if c == "\\": out.append("\\\\")
        elif c == "\n": out.append("\\n")
        elif c == "\t": out.append("\\t")
        elif c == " " and i == 0: out.append("\\ ")
        elif ord(c) < 0x20: out.append("\\u%04x" % ord(c))
        else: out.append(c)
    return "".join(out)


def parse_properties(text):
    values, pending = {}, ""
    for raw in text.split("\n"):
        line = pending + raw.lstrip() if pending else raw
        if line.endswith("\\") and not line.endswith("\\\\"):
            pending = line[:-1]; continue
        pending = ""
        if not line.strip() or line.lstrip().startswith(("#", "!")): continue
        match = re.match(r"((?:[^=:\\\s]|\\.)+)\s*[=:]\s?(.*)$", line.lstrip())
        if not match: raise SystemExit(f"Unreadable properties line: {line[:60]}")
        values[unescape(match.group(1))] = unescape(match.group(2))
    return values


def catalog(language):
    return parse_properties((RESOURCES / "catalog" / f"{language}.properties").read_text(encoding="utf-8"))


def quote(value):
    out = ['"']
    for c in value:
        if c == "\\": out.append("\\\\")
        elif c == '"': out.append('\\"')
        elif c == "\n": out.append("\\n")
        elif c == "\t": out.append("\\t")
        elif ord(c) < 0x20 or c in "  \u0085": out.append("\\u%04x" % ord(c))
        else: out.append(c)
    out.append('"')
    return "".join(out)


def render(language):
    values = {k: v for k, v in catalog(language).items() if not k.startswith(EXCLUDED)}
    keys = sorted(values, key=lambda k: k.split("."))
    leaves = set(keys)
    for key in keys:
        parts = key.split(".")
        for i in range(1, len(parts)):
            if ".".join(parts[:i]) in leaves: raise SystemExit(f"{key} is nested under the text {'.'.join(parts[:i])}")
    groups = [g for g in SECTIONS if any(k.split(".")[0] == g for k in keys)]
    missing = sorted({k.split(".")[0] for k in keys} - set(groups))
    if missing: raise SystemExit(f"No section heading for: {', '.join(missing)}")
    lines = [HEADER[language].rstrip("\n")]
    for group in groups:
        lines += ["", f"# {SECTIONS[group][language]}"]
        open_path = []
        for key in (k for k in keys if k.split(".")[0] == group):
            parts = key.split(".")
            common = 0
            while common < min(len(open_path), len(parts) - 1) and open_path[common] == parts[common]: common += 1
            open_path = open_path[:common]
            for depth in range(common, len(parts) - 1):
                lines.append("  " * depth + parts[depth] + ":"); open_path.append(parts[depth])
            lines.append("  " * (len(parts) - 1) + parts[-1] + ": " + quote(values[key]))
    text = "\n".join(lines) + "\n"
    if len(text.encode("utf-8")) > 65536: raise SystemExit(f"translation/{language}.yml would exceed 64 KiB")
    return text


def git(*args):
    return subprocess.run(["git", *args], cwd=ROOT, check=True, capture_output=True, text=True).stdout


def release_tags():
    tags = [t for t in git("tag").split() if re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", t)]
    return sorted(tags, key=lambda t: tuple(int(p) for p in t.split(".")))


def flatten(prefix, value, out):
    if isinstance(value, dict):
        for key, inner in value.items(): flatten(prefix + [str(key)], inner, out)
    elif isinstance(value, list):
        out[".".join(prefix) + "[]"] = "\n".join(str(v) for v in value)
    elif value is not None:
        out[".".join(prefix)] = str(value)


def released(language, tag):
    """Every default a release shipped for a language: its catalog and its operator file."""
    found = {}
    path = f"core/src/main/resources/translation/catalog/{language}.properties"
    try: found.update(parse_properties(git("show", f"{tag}:{path}")))
    except subprocess.CalledProcessError: pass
    try: yml = git("show", f"{tag}:core/src/main/resources/translation/{language}.yml")
    except subprocess.CalledProcessError: yml = None
    if yml is not None:
        import yaml
        flatten([], yaml.safe_load(yml) or {}, found)
    return found


def history(language, catalog_only=False):
    current = catalog(language)
    old = set()
    for tag in release_tags():
        if catalog_only and tuple(int(p) for p in tag.split(".")) < FIRST_CATALOG_RELEASE: continue
        values = released(language, tag) if not catalog_only else {}
        if catalog_only:
            try: values = parse_properties(git("show", f"{tag}:core/src/main/resources/translation/catalog/{language}.properties"))
            except subprocess.CalledProcessError: values = {}
        for key, value in values.items():
            if current.get(key) != value: old.add((key, value))
    return old


def write_history(language):
    entries = sorted(history(language))
    lines = [f"# Generated by ci/messages.py history: default texts of released versions ({language}).",
             "# An operator value equal to one of them was never changed and follows the current default."]
    lines += [escape(key).replace("=", "\\=").replace(":", "\\:") + "=" + escape(value) for key, value in entries]
    return "\n".join(lines) + "\n"


def read_history(language):
    path = RESOURCES / "history" / f"{language}.properties"
    found = set()
    if not path.exists(): return found
    for raw in path.read_text(encoding="utf-8").split("\n"):
        if not raw or raw.startswith("#"): continue
        match = re.match(r"((?:[^=\\]|\\.)+)=(.*)$", raw)
        found.add((unescape(match.group(1)), unescape(match.group(2))))
    return found


def main():
    action = sys.argv[1] if len(sys.argv) > 1 else "check"
    keys = {language: set(catalog(language)) for language in LANGUAGES}
    for language in LANGUAGES[1:]:
        if keys[language] != keys["en"]:
            raise SystemExit(f"{language}.properties keys differ from en: {sorted(keys[language] ^ keys['en'])[:8]}")
    if action == "render":
        for language in LANGUAGES: (RESOURCES / f"{language}.yml").write_text(render(language), encoding="utf-8")
    elif action == "history":
        (RESOURCES / "history").mkdir(exist_ok=True)
        for language in LANGUAGES: (RESOURCES / "history" / f"{language}.properties").write_text(write_history(language), encoding="utf-8")
    elif action == "check":
        for language in LANGUAGES:
            if (RESOURCES / f"{language}.yml").read_text(encoding="utf-8") != render(language):
                raise SystemExit(f"translation/{language}.yml is out of date: run python3 ci/messages.py render")
            if release_tags():
                missing = history(language, catalog_only=True) - read_history(language)
                if missing:
                    raise SystemExit(f"translation/history/{language}.properties misses {len(missing)} released defaults "
                                     f"(e.g. {sorted(missing)[0][0]}): run python3 ci/messages.py history")
        print("Message files match the catalogs.")
    else:
        raise SystemExit(__doc__)


if __name__ == "__main__":
    main()
