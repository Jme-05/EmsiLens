# EmsiLens

EmsiLens inspects the information a Minecraft client exposes when joining a Paper server and provides an optional cryptographic verification protocol for a companion launcher/mod.

## Requirements

- Paper/Minecraft `26.1.2` or `26.2`
- Java `25`

## Features in 0.3.0

- English is the default language; Spanish can be selected at runtime.
- Records the declared brand, protocol, platform, ping, locale, client view distance, detected mods, and raw mod identifiers.
- Recognizes observable signals from Vanilla, Fabric, Forge, NeoForge, Quilt, and several known clients.
- Detects Bedrock players when Geyser or Floodgate is installed.
- Stores every connection without a history limit in `plugins/EmsiLens/players/<uuid>.json`.
- Automatically migrates legacy `players.yml` data and keeps that file as a backup.
- Reports changes in platform, brand, client family, loader, mods, protocol, and launcher state.
- Supports `detailed`, `compact`, and `silent` notification modes.
- Hides all EmsiLens commands from non-operator players and only permits operators to execute them.
- Provides the server side of an HMAC-SHA256 launcher verification protocol.

## Commands

Command names and arguments always remain in English, regardless of the selected message language.

- `/emsilens info [player]`: current inspection or last saved connection.
- `/emsilens history <player> [page]`: complete paginated connection history.
- `/emsilens mods <player> [page]`: detected mods and raw identifiers.
- `/emsilens compare <player>`: changes between the two latest connections.
- `/emsilens list`: active inspected connections.
- `/emsilens status`: plugin, storage, and integration status.
- `/emsilens reload`: reload configuration and language files.
- `/emsilens language <english|spanish>`: change the global plugin language.
- `/emsilens help`: command help.

Alias: `/elens`.

## Installation

1. Build with `mvn clean verify`.
2. Copy `target/EmsiLens-0.3.0.jar` into the server's `plugins/` directory.
3. Start Paper and review `plugins/EmsiLens/config.yml`.

Launcher verification is optional and not required by default. Do not enable `verification.required` until the companion launcher/mod and its trusted signing backend are ready and tested.

## Languages

The active language is stored in `config.yml`:

```yaml
language: english
```

EmsiLens creates editable `messages_en.yml` and `messages_es.yml` files in its data folder. `/emsilens reload` reloads both the configuration and the active message file.

## Player storage

Each UUID receives a separate JSON file containing all of that player's connections. Captures from the same live session update the existing connection instead of creating duplicates. Files are replaced atomically to reduce corruption risk.

The legacy `players.yml` file is never deleted during migration. A `migration-json-v1.done` marker prevents duplicate migrations on later starts.

## Launcher states

- `Unverified`: no companion client was detected; Paper cannot identify a regular or custom launcher by itself.
- `Pending`: the companion client received the challenge and EmsiLens is waiting for its signed token.
- `Verified`: UUID, challenge, timestamps, and signature were validated.
- `Invalid token` or `Expired token`: verification failed and the exact translated reason is displayed.

## Verification protocol

EmsiLens generates `plugins/EmsiLens/secret.key` on first startup. Keep that key only on the server or a trusted backend; never ship it inside a launcher or mod.

1. The plugin sends `v1|challenge|issuedAtEpoch|expiresAtEpoch` through `emsilens:challenge`.
2. The backend signs `v1|uuid|launcherId|issuedAtEpoch|expiresAtEpoch|challenge` with HMAC-SHA256.
3. The final token is `base64url(payload).base64url(hmacSha256(payload))`.
4. The companion mod sends the token through `emsilens:verify`.

## Detection limits

Client brand, ping, locale, view distance, and mod identifiers are controlled by the client and may be missing or spoofed. A Paper plugin cannot directly read a player's `mods` folder, launcher name, operating system, or running processes. Treat EmsiLens results as security context, not standalone proof for punishment.

## Permission

`emsilens.admin` grants every command and notification and defaults to operators only. EmsiLens also removes its command labels from the command list sent to non-operator players.

License: MIT-0.
