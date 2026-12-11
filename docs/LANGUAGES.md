[← All docs](README.md)

# Messages and languages

Connection Guard speaks English (`en`), German (`de`) and Spanish (`es`), and you can change every text players and staff see: kick screens, staff lines, command replies, help and the labels of Discord webhooks.

## Choose a language

```yaml
message-language: de
```

Set it in `config.yml`, then `/cg reload`. Command names, permissions, placeholders and machine values such as `UNKNOWN`, `DENY` or provider IDs stay the same in every language. A few technical console lines from startup and libraries stay in English.

## Change a text

The texts are in `translation/<language>.yml` in the plugin folder, for example `plugins/ConnectionGuard/translation/en.yml`. Edit a line and run `/cg reload`:

```yaml
messages:
  vpn-block: "&f&lPlease turn off your VPN\n\n&7Need an exception? Ask us on discord.gg/example"
```

- `\n` starts a new line; the kick screen adds the support code below your text.
- Placeholders such as `%NAME%`, `%COUNTRY%` or `{0}` are filled in by Connection Guard. A text can use the placeholders its default uses.
- To go back to the default, delete the line.

A good kick screen names the rule and tells a legitimate player how to get help. Keep staff commands and secrets out of player-facing texts.

## Colours

Texts use `&` codes: `&0` to `&f` for the 16 named colours, `&l`, `&o`, `&n`, `&m`, `&k` for formatting and `&r` to reset. Hex colours work in two forms, `&#ff5500` and `&x&f&f&5&5&0&0`, on Paper, Folia, Spigot, Velocity and BungeeCord alike. A client or Spigot server older than 1.16 cannot show hex colours; it gets the nearest of the 16 named colours, the same one on every platform.

## Updates keep your texts

**Texts you never changed follow the new defaults.** Every default text a released version shipped is bundled (`translation/history/<lang>.properties`). A value in your file that equals one of them counts as unchanged, so it shows the current default after an update. Texts you wrote stay exactly as they are.

**Outdated files of `en`, `de` and `es` are refreshed once.** When such a file still holds old default texts, Connection Guard rewrites it from the current template and puts your own texts back in their places. The console says so in one line. If the file had own texts (or texts for keys that no longer exist, such as the old help list), the previous file is kept as `translation/<lang>.yml.bak`. Nothing is rewritten when an own text has no place in the current template; that file still gets the new defaults for its unchanged texts. Custom languages (any other file name) are never rewritten.

The plugin selects `translation/<message-language>.yml` on every startup and reload. If a bundled language file is missing, it is copied again. Missing keys fall back to the defaults of the selected language.

## Your own language

Set `message-language` to a new name, for example `pt-BR`, and run `/cg reload`. Connection Guard creates `translation/pt-BR.yml` from the English template for you to translate; keys you leave out use English.

The name is 1–32 ASCII letters, digits, underscores or hyphens, beginning with a letter, without `.yml`, spaces or folders. Built-in names are case-insensitive (`DE` loads German defaults and selects `DE.yml`). Symlinks, non-files and files larger than 64 KiB are refused.

## Placeholders in detail

The original `%NAME%`, `%IP%`, `%ENTRY%` and documented geo/info placeholders remain supported in their corresponding templates. Operational templates use positional `{0}`, `{1}` and so on; keep their slots. Substitutions are literal and performed once, so a value that looks like a placeholder cannot insert another value. Rich webhook formatting omits names, UUIDs and provider free text unless you opt in; text webhook templates contain exactly the placeholders you configure ([webhooks](WEBHOOKS.md)).

## When a reload is refused

The plugin reads and checks the selected message file and the complete settings before anything changes. An invalid language name, file, text or placeholder refuses the reload; the reply names the key at fault, and the active messages and settings stay. Correct the file and reload again. A newly missing language file may be copied while the reload is prepared; copying alone does not activate it.

A decision uses one set of messages from its start to its end, so a reload in between never mixes languages in one notice. Changing the language does not change the detection cache or the voting threshold.

## Tests and limits

Shared regression cases cover complete schemas, Unicode, fallback and custom-file retention, supported placeholders, literal substitutions, path, symlink and size limits, invalid message types and translated webhook payloads. [Native fixtures](../ci/fixtures/languages/README.md) exercise the real Bukkit and BungeeCord YAML implementations and Velocity login, command and reload paths. They are synthetic tests, not translations reviewed by every community.
