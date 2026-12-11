# Lounge contract (version 2)

How the Lounge home screen reads Cable TV. The code lives in `data/Contract.kt` (identical in the Lounge repo apart from the `package` line), `data/FavoritesProvider.kt`, `data/ContinueShare.kt`, `data/FavoritesShare.kt`, `data/LastWatchedShare.kt` and `data/StateShare.kt`. Version 2 is additive: every version 1 path, column and link works unchanged.

## Shared file and drift check

`Contract.kt` is the single source for the authority, paths, column lists, feature names and link builders. `contract.sha256` at the repo root holds the SHA-256 of the file after removing the one line that starts with `package `, normalizing CRLF to LF and hashing the UTF-8 bytes. `ContractTest` recomputes it, so changing the file without updating the hash fails CI. The Lounge repo has the same file and test, and both hash files must hold the same value. Change the contract in both repos in the same release.

## Provider paths

Authority `content://com.dallas.cabletv.favorites`. Read only: insert, update and delete throw. Unknown paths return null.

| Path | Columns | Notes |
| --- | --- | --- |
| `/channels` | `CHANNEL_COLUMNS` | The active profile's favorites with what is on now and next. Build 96 and later. |
| `/last` | `CHANNEL_COLUMNS` | The channel last watched, zero or one row. Build 128 and later. |
| `/continue` | `CONTINUE_COLUMNS` | Continue Watching and Next Up, merged most recent first. Build 128 and later. |
| `/image/<kind>/<id>` | file | A picture for a `/continue` row. `kind` is `backdrop` or `poster`. Opened with `openFile`, mode `r`. The `image` column of `/continue` holds the full URI. |
| `/meta` | `META_COLUMNS` | New in contract 2, see below. |

Rows never carry a stream address or a login.

### /meta

Exactly one row:

- `contract`: 2.
- `build`: Cable TV `BuildConfig.VERSION_CODE`.
- `features`: `channels,last,continue,image,busy`. Lounge must not read a path whose feature is absent when `/meta` answered.
- `busy`: 1 while a recording is running, or a channel or title is playing (or paused) with the app on screen. Otherwise 0.
- `updated_at`: epoch milliseconds of the last change to `busy` or the profile. Lounge treats `busy=1` older than 6 hours as stale. This matters because a crash or a kill while recording cannot write `busy=0`; the next start of Cable TV corrects it.
- `profile`: the active profile's display name, or empty.

When the state file is missing, `busy=0` and `updated_at=0`.

How busy is set: `RecordingService` calls `StateShare.setRecording` when a recording starts and ends. Playback is derived from `HomeAssistantReporter.nowPlaying`, which already goes idle when the app leaves the screen (`HomeAssistantReporter.clearAll()` on `ON_STOP`), and `App.kt` forwards it to `StateShare.setPlaying`.

## Provider purity

`query` and `openFile` read files and `BuildConfig` only. No network calls, and no `SettingsStore` or encrypted preferences. Cable TV does the work earlier and saves the result:

| Path | File | Written by |
| --- | --- | --- |
| `/channels` | `shared_favorites.json` | `FavoritesShare.save` when channels or favorites change |
| `/last` | `shared_last_watched.json` | `LastWatchedShare.save` when a channel is watched |
| `/continue` | `shared_continue.json` | `ContinueShare.invalidate`, called when Cable TV's shelves load, in the background |
| `/meta` | `shared_state.json` | `StateShare`, when busy or the profile changes |

Each write is temp file then rename, and `notifyChange` fires on the matching URI only when the content changed. `ContinueShare` fetches the pictures at write time into `cacheDir/lounge_images` (kept a day, removed when the title leaves the list) and `openFile` serves only ids in the snapshot, never fetching. If building the list fails, the previous snapshot stays.

## Links

- `cabletv://live`: live TV on the last channel.
- `cabletv://channel?id=<id>`: a channel by the provider's id (also `number=`, `name=`, or `cabletv://channel/12`).
- `cabletv://jellyfin/<itemId>`: opens the details page of a Jellyfin title so it can be resumed. The id must match `[A-Za-z0-9-]{1,64}`. This is what Lounge uses for Continue Watching rows. It was undocumented before this file, as were `/continue` and `/image`.

## Caller check

`FavoritesProvider.checkCaller` requires `callingPackage` to be Cable TV itself or `com.dallas.lounge`. On Android 9 and later it also computes the caller's signing certificate SHA-256 and compares it with `BuildConfig.LOUNGE_CERT_SHA256`. This release only logs, and never blocks the caller:

- Expected value empty (the default): the caller's hash is written to the debug log once per process as `Lounge certificate sha256 = ...`, and the caller is allowed.
- Expected value set and different: a warning is logged and the caller is still allowed.

`LOUNGE_CERT_ENFORCE` (default false) exists as a build field but nothing reads it yet. Enforcement is a later release, so a wrong hash cannot blank Lounge in the meantime.

### Setting the Lounge certificate hash

1. Install a build of Cable TV, turn on debug logging (Settings, or from the phone companion), and open the Lounge home screen so it reads Cable TV.
2. Read the debug log and find `Lounge certificate sha256 = <64 hex characters>`. The log is only written while debug logging is on, and the line appears once per process, so restart Cable TV if it is not there.
3. Save that value as `LOUNGE_CERT_SHA256` in the CI secrets or variables for the Cable TV repo (the build reads the environment variable or the Gradle property of that name). Rebuild. The log line then only appears as a warning if the hash differs.
4. Use the release signing certificate of Lounge. A debug build of Lounge has a different certificate and will log a warning.
5. After a release with no warnings on every TV, set `LOUNGE_CERT_ENFORCE=true` in the later enforcement release.

## Trade-offs

### PACKAGE_SOURCE_STORE on Lounge self updates

Lounge installs updates with the package installer (this section is written from the improvement plan, so check it against the Lounge repo). Declaring the update's package source as a store makes Android treat Lounge as the installer of record and lets updates install without the extra "unknown source" confirmation on newer Android versions. The cost is that the installer of record for Cable TV and Lounge becomes Lounge, and the claim is not backed by a real store: anything that trusts "installed from a store" now trusts Lounge. The risk is bounded because Lounge only installs files that pass the digest and signature precheck, and the owner is the only one who can publish them. It is kept because the TV has no other way to update without a confirmation prompt that a remote user cannot press.

### Cleartext traffic

`android:usesCleartextTraffic="true"` stays on. Cable TV talks to IPTV providers, Jellyfin servers and Home Assistant that are commonly plain `http://` addresses, often on a local network address or a raw IP, where no certificate can exist. Blocking cleartext would break those setups. It could later be scoped with a network security config that allows cleartext only to private address ranges and user-entered hosts, but hosts are entered by the user at run time, which a static config cannot name. The mitigation is that logins and addresses are masked in logs, and stream addresses never leave through the provider.

### Six digit pairing code

The phone sign-in server (`PhoneSignInServer`) protects the page with a six digit code shown on the TV. Six digits is only about 20 bits, so on its own it can be guessed. It is acceptable because the server only runs while the sign-in screen is open, is reachable only on the local network, closes after ten wrong codes, and the code expires. A longer code would be harder to type from a couch with a remote, which is what the code is for.
