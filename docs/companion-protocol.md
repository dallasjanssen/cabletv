# Phone companion: design and protocol

This is the contract between the parts of the phone companion. The TV side, the phone side and
the Android TV remote library are built separately against it, so anything another part relies on
is written down here. When the code and this document disagree, fix one of them.

## Parts

| Part | Where | What it does |
| --- | --- | --- |
| Shared core | `data/companion/CompanionProtocol.kt`, `data/companion/CompanionIdentity.kt`, `data/companion/CompanionDevice.kt` | Constants, message framing, the pairing proof, keystore identities and TLS contexts. Used by both sides. |
| TV server | `data/companion/server/` plus hooks in `ui/App.kt` and `ui/Settings.kt` | Runs inside the TV app while it is on screen. Answers paired phones: remote keys, channel links, what is playing, settings and sync. |
| Phone app | `data/companion/client/`, `ui/companion/`, routing in `MainActivity.kt` | What a phone shows: My TVs, pairing, remote, now playing, settings, sync, and Watch on this phone. |
| Android TV remote | `data/atvremote/` | Talks to the TV's own Android TV Remote Service, the same one Home Assistant uses, for power, volume, Home and opening the app while it is closed. Used by the phone app. |

Phone or TV: `isTelevision(context)` in `data/companion/CompanionDevice.kt` decides. It is true when
`packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)` is true or
`UiModeManager.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION`. Everything else is a phone.

## Discovery

The TV registers a network service with `NsdManager` while the app is on screen, and removes it
when the app leaves the screen.

- Service type: `_cabletv._tcp` (`CompanionProtocol.SERVICE_TYPE`)
- Service name: the TV's name from `tvDeviceName(context)`. NSD may add a suffix when two TVs share
  a name, so the phone never relies on the name to identify a TV.
- Port: `CompanionProtocol.DEFAULT_PORT` (8766), or any free port when that one is taken.
- TXT attributes: `id` = the TV's install id, a random UUID created once and kept in the TV's
  companion preferences. `v` = `CompanionProtocol.PROTOCOL_VERSION` as a string.

The phone browses for the same service type, resolves each one for host and port, and matches it
to a paired TV by `id`. A paired TV that is not found shows as "Cable TV is closed or the TV is off".
The phone also offers adding a TV by IP address and port, for networks where discovery is blocked.

## Transport

- TLS 1.2 or newer over TCP. Both sides use `CompanionIdentity.sslContext(role)`: the TV uses
  `IdentityRole.TV`, the phone uses `IdentityRole.PHONE`.
- The TV's server socket sets `needClientAuth = true`, so every connection presents the phone's
  certificate.
- Neither side trusts a certificate authority. Both accept any certificate during the handshake,
  then check the other side's certificate fingerprint (`CompanionIdentity.fingerprint`) against
  what pairing stored. This is what makes the connection private: a TV only acts on phones it
  paired with, and a phone only talks to the TV it paired with.
- Messages are UTF-8 JSON objects, one per line, ending in `\n`. `CompanionLineChannel` reads and
  writes them and refuses a line longer than `CompanionProtocol.MAX_LINE_BYTES` (2 MiB).
- A request carries an integer `id`. Its reply carries the same number in `re`. Messages the TV
  sends on its own, such as `state`, carry no `re`.
- The phone sends `ping` every 20 seconds. The TV closes a connection that has sent nothing for
  60 seconds, and keeps at most 4 connections at once.

## Pairing

A phone pairs once per TV. Pairing proves the person can see the TV screen, and binds the two
certificates together so nobody in the middle can stand in for either side.

1. The phone connects and sends `hello`. The TV answers `welcome` with `"paired": false` when it
   does not know the phone's certificate.
2. The phone sends `pair_start` with its name. The TV makes a 6-digit code
   (`CompanionProtocol.newPairCode()`) and shows it over whatever is on screen:
   "Pair Pixel 10? Enter this code on the phone: 482 913", with a Cancel button. The code lasts
   2 minutes (`PAIR_CODE_LIFETIME_MS`). A new `pair_start` replaces the old code.
3. The person types the code on the phone. The phone sends `pair_finish` with
   `proof = CompanionProtocol.pairingProof(code, tvFingerprint, phoneFingerprint)`, where
   `tvFingerprint` is the fingerprint of the certificate the TV presented in this TLS session, and
   `phoneFingerprint` is the phone's own.
4. The TV computes the same proof from its own certificate and the certificate the phone
   presented, and compares with `CompanionProtocol.proofMatches`. On a match it stores the phone's
   fingerprint (hex), name and the time, closes the code, and answers `paired`. The phone stores
   the TV's id, name, fingerprint, host and port.
5. Five wrong proofs (`PAIR_MAX_WRONG`) close the code with `locked`. An expired code answers
   `code_expired`. Cancel on the TV closes the code, and a later `pair_finish` answers
   `code_expired`.

Someone who records the exchange could try all million codes offline against the proof. That is the
same trade-off as Android TV's own remote pairing, and acceptable on a home network.

The TV lists paired phones in Settings, Set up with your phone, with a Remove button for each.
Removing a phone closes its open connections. Paired phones are kept in the TV's own companion
preferences, which backups and sync leave out on purpose: a pairing belongs to one TV.

## Messages

Every message has a `type`. Requests from the phone also have `id`.

| Phone sends | TV answers | Notes |
| --- | --- | --- |
| `hello` `{phone_name, app_build}` | `welcome` `{paired, tv_name, tv_id, app_build, pin_set, protocol, features}` | Allowed before pairing. `pin_set` only when paired. `features` is described below. |
| `pair_start` `{phone_name}` | `ok` | Allowed before pairing. Shows the code on the TV. |
| `pair_finish` `{proof}` | `paired` `{tv_name, tv_id}` or `error` | Allowed before pairing. |
| `ping` | `pong` | Allowed before pairing. |
| `get_state` | `state` | See below. |
| `key` `{key}` | `ok` | `key` is a name from `CompanionProtocol.REMOTE_KEYS`. The TV presses it in the TV app (key down, then key up). |
| `open` `{link}` | `ok` | A `cabletv:` link, handled exactly like one from Home Assistant. Anything else is `bad_request`. |
| `get_favorites` | `favorites` `{favorites: [{id, name, number, logo, active}]}` | The favorites of every profile on the TV that are in the channel list, sorted by number. `number` is 0 and `logo` is left out when unknown. `active` is true when the profile active on the TV has it. |
| `set_favorite` `{channel_id, favorite}` | `favorites`, the same as `get_favorites`, or `error` | No PIN. Adds or removes a favorite of the active profile. See Favorites. |
| `get_settings` `{pin?}` | `settings` `{settings}` | PIN rules apply. |
| `put_settings` `{pin?, settings}` | `saved` `{messages, settings}` or `error` | PIN rules apply. |
| `export_sync` `{pin?, sections}` | `sync_data` `{data}` | PIN rules apply. |
| `import_sync` `{pin?, data}` | `saved` `{messages}` or `error` | PIN rules apply. |
| `get_lineup` `{pin?}` | `lineup` `{lineup}` | PIN rules apply. `lineup` is a summary: row counts, whether an OpenRouter key is saved (never the key itself), the model, and the build's `state`, `message`, `done` and `total`. |
| `put_lineup` `{pin?, csv}` or `{pin?, builtin: true}` | `saved` `{messages, lineup}` or `error` | Loads the lineup from pasted CSV, or the one built into the TV app. An empty lineup is refused. |
| `put_lineup_key` `{pin?, openrouter_key?, openrouter_model?}` | `saved` `{messages, lineup}` | A missing field is left as it is. An empty key clears the saved one. |
| `build_lineup` `{pin?}` | `saved` `{messages, lineup}` or `error` | Starts the model pass on the TV in the background, so it can take minutes. The phone polls `get_lineup` for progress. Refused while a build runs, or when the lineup, key or model is missing. |
| `get_debug_log` `{pin?}` | `debug_log` `{enabled, log}` | PIN rules apply. See Debug log. |
| `set_debug_log` `{pin?, enabled?, clear?}` | `debug_log` `{enabled, log}` | PIN rules apply. `enabled` turns logging on or off. `clear` empties the log first. |
| `get_grid` `{group, start_ms, offset?, limit?}` | `grid` `{groups, group, start_ms, end_ms, total, channels}` | Browsing, no PIN. The guide as the TV draws it. See Browsing the TV. |
| `search` `{query}` | `results` `{channels, titles}` | Browsing, no PIN. Up to 40 of each. |
| `get_library` `{kind, offset?, limit?}` | `library` `{items, total}` | Browsing, no PIN. `kind` is `movies` or `series`. Up to 100 per page. |
| `open_title` `{source, media_type, title_id}` | `ok` | Opens a movie or show on the TV. The TV asks for its PIN when the title is locked. |

Every message except `hello`, `pair_start`, `pair_finish` and `ping` answers `not_paired` until the
phone has paired.

`features` in `welcome` lists what the TV can do beyond the first version of the protocol, by the
names in `CompanionProtocol.Features`: `set_favorite`. A TV from before the list existed leaves it
out, and the phone reads that as an empty list. The phone checks it before it offers something,
because an older TV answers a request it does not know with `bad_request`. An addition that older
phones can ignore gets a name here, and `protocol` stays as it is.

### What is playing

The TV sends `state` in answer to `get_state`, and on its own to every paired connection whenever
the screen or what is playing changes, at most once a second.

```json
{"type": "state", "screen": "live", "state": "playing", "kind": "live",
 "title": "SportsCenter", "channel": "ESPN", "channel_number": 206, "channel_id": "1234",
 "start": "2026-11-24T18:00:00Z", "end": "2026-11-24T19:00:00Z", "image": "http://..."}
```

`screen` is one of `live`, `home`, `guide`, `on_demand`, `search`, `settings`, `welcome`, `multi`.
The other fields are the same as the Home Assistant now playing message (`nowPlayingJson`), without
`event` and `device`, so the two can never drift apart.

### Favorites

`set_favorite` says what should be so, not that it should change: `favorite` is `true` or `false`,
and sending the same one twice does nothing more. The channel is in `channel_id`, because `id` is the
number of the request.

- It changes only the favorites of the profile active on the TV. `get_favorites` lists the favorites
  of every profile, so a channel that another profile also has stays in the list after it is
  removed, with `active` false. A star on the phone shows `active`. An older TV leaves `active` out,
  and the phone then treats every entry as a favorite.
- Only a channel in the TV's list can be added. An unknown or hidden one answers `invalid`, and
  `busy` while the TV has no channels loaded. Any id can be removed, so a favorite whose channel is
  gone can be cleared.
- It needs no PIN, for a locked channel either. Playing that channel still asks for the PIN on the
  TV screen.
- The TV shows the change at once, as if it was made there.
- `grid` and `results` do not say which channels are favorites. The phone matches their `id`
  against the favorites list, so there is only one answer to keep up to date. The TV does not
  announce changes made on the TV, so the phone reads the list again when it needs a fresh one.

### Settings

`get_settings` answers:

```json
{"type": "settings", "re": 5, "settings": {
  "live": {"server": "", "username": "", "password": "", "playlist": "", "guide": "",
           "stalker_portal": "", "stalker_mac": "", "connected": true, "channel_count": 812,
           "subscription_expiry": 0},
  "library": {"server": "", "signed_in": false},
  "channels": {"hidden": "", "locked": "", "strip_prefixes": false},
  "home_assistant": {"webhook": ""},
  "profiles": [{"id": "main", "name": "Main", "active": true}],
  "pin_set": false}}
```

- `live` holds the same fields as Settings, Live TV, including the password, because the phone
  edits them. They only travel over the paired TLS connection.
- `channels.hidden` is the active profile's hidden filters, the same as Settings, Channel list.

`put_settings` takes any of these sections, each optional:

- `live`: any of the live fields. The TV fills the missing ones from what is saved, then runs the
  same check as Check and save (`checkLiveLogin`). A failed check answers `error` `invalid` with
  the same message the TV would show, and nothing is saved.
- `library`: `{server, username, password}` signs in to Jellyfin like Settings, Movies & Shows
  (`signInJellyfin`). `{sign_out: true}` signs out the active profile.
- `channels`: any of `hidden` (active profile), `locked`, `strip_prefixes`.
- `home_assistant`: `{webhook}`, normalized with `normalizeWebhookUrl` and checked with
  `isWebhookUrl`.

A change takes effect on the TV straight away, as if it was made on the TV, including reloading the
channels after a login change. `saved` carries the messages the TV would show, such as
"Live TV is connected.", and the settings as they are now.

### Sync

Sync copies chosen parts from one place to another. A place is a paired TV or the phone itself. The
phone exports from a TV and imports into a TV, and it can also keep its own copy, so it can be copied
from as well. Each part is a key under `sections`:

```json
{"format": 1, "source_tv": "Living Room TV", "sections": {
  "logins": {"xtream_server": "", "xtream_user": "", "xtream_pass": "", "m3u_url": "",
             "epg_url": "", "stalker_url": "", "stalker_mac": "", "jellyfin_server": "",
             "jellyfin_token": "", "jellyfin_user_id": "", "subscription_expiry": 0},
  "channels": {"hidden_filters": "", "strip_prefixes": false,
               "profiles": [{"name": "Main", "hidden_filters": null}]},
  "favorites": {"profiles": [{"name": "Main", "favorites": ["1234", "5678"]}]},
  "lock": {"pin_record": "", "locked_filters": ""},
  "lineup": {"revision": 0, "builtAtMs": 0, "lineup": [], "assignments": {}, "overrides": {},
             "genreBlocks": {}, "openRouterKey": "", "openRouterModel": ""}}}
```

`export_sync` takes `sections`, a list of the keys wanted, and answers with only those.
`import_sync` applies each section present:

- `logins` replaces those settings on the target. There is no login check, because the source TV
  already uses them. The target reloads its channels.
- `channels` sets the household hidden filters and the prefix setting, and each profile's own
  hidden filters (`null` clears a profile's own filters, so it uses the household ones).
- `favorites` replaces each profile's favorites.
- `lock` sets the PIN (`pin_record` is the stored salt and hash, so the PIN never travels as typed;
  empty removes the PIN) and the locked groups.
- Profiles are matched by name, ignoring case. A profile missing on the target is created.
- `lineup` replaces the whole channel lineup on the target: the lineup rows, the person's
  overrides, the model's assignments, the genre blocks, and the OpenRouter key and model. The
  target then reloads its channels. A copy with no lineup rows is refused, so it cannot wipe the
  target's lineup. The lineup holds only public channel names and numbers and the key, so it
  never includes stream addresses or logins.

A phone can keep a copy of a TV's setup: it asks for `export_sync` with every section and stores the
sync file encrypted on the phone, one copy per TV. Restoring sends that file back with `import_sync`.
No new message is needed for this, and the TV keeps nothing extra.

The phone also has one copy of its own, kept under the id `this-phone`, separate from the per-TV
copies. Copying to the phone asks the TV for the chosen sections with `export_sync` and merges them
into that copy: a section that was chosen is replaced, and a section that was not keeps its older
value. The phone's own setup, the one Watch on this phone uses, takes the place of the copy's wherever
it was changed after that section was last copied to the phone, or when there is no copy. Live TV
and Jellyfin logins are decided separately, and favorites and hidden filters per profile. Something
the phone never had is not sent as blank. Copying from the phone
sends only the sections it holds, with `import_sync`, after the same review as any other sync. A copy kept on the phone is always encrypted.

Every sync, including a restore, reads what the target TV has for the same sections first, with
`export_sync`. Settings that exist on both sides with different values are shown to the person, who
chooses the copy's value or the TV's for each one. The chosen file is then sent with `import_sync`.
Settings that only one side has are never treated as differences. This review is done on the
phone, so the TV needs no new message.

Never part of sync: the Home Assistant webhook, the last channel, recents, resume points, track
choices, reminders, recordings and paired phones. They belong to one TV.

### Browsing the TV

The phone's Guide, Search and Library tabs read the TV's own lists. Browsing never changes what the
TV shows. Only a choice does: `open` with a channel link tunes the TV, and `open_title` opens a
movie or show the way choosing it in On Demand does.

- `get_grid` is the guide grid. `group` is one of the TV's categories, taken from `groups` in the
  answer: Favorites, Recently watched, All channels, or a provider group. The favorites and recent
  channels are the active profile's. `start_ms` is the epoch time the window starts at, and the
  window is four hours. The app sends a half hour boundary, as the TV's guide does.
- `grid` answers `groups`, `group`, `start_ms` and `end_ms` (the window), `total` (channels in the
  category) and `channels`. Each channel is `{id, number, name, locked, programs}`, where
  `programs` are the programmes overlapping the window, `{title, start, end, desc?, on_now}`, with
  times as ISO 8601 text. An empty `programs` means the guide has nothing for that channel.
  Page through a long category with `offset` and `limit` (up to 60 per page).
- The programmes come from the same guide data the TV's grid draws, so the two cannot disagree.
- `results` answers `channels` (guide channels) and `titles`: each `{id, source, media_type, name,
  year?, locked, image?}`. `image` is the poster's address. It is left out for a locked title, for a
  title without one, and when the address holds a login. A Jellyfin token is taken off it. An older TV
  never sends it.
- `library` answers `items` (titles, sorted by name) and `total`. Ask for the next page with
  `offset`.
- `locked` is set when the TV's lock would ask for the PIN. The browse messages never need the PIN,
  because they only list names. Playing or opening a locked channel or title still asks for the PIN
  on the TV screen, as it always does.

### Debug log

The TV keeps a debug log while debug logging is on. The phone turns it on and off from the Debug
tab of a TV's screen. The log records playback and phone connection events, such as a channel
loading, a player error or a phone pairing. Each line goes through the same redaction as crash
reports, so stream addresses, logins and Authorization headers are hidden before a line is kept.
Nothing is written while logging is off. The log is kept in the TV's app storage and is cut back
to its newest part once it passes about 256 KB. It is never part of sync.

`debug_log` answers with `enabled` (whether logging is on) and `log` (the text, oldest line first).
Both requests need the PIN when the TV has one, because the log shows what was watched.

### PIN rules

When the TV has a parental PIN, `get_settings`, `put_settings`, `export_sync` and `import_sync`
need `pin`. Without it the TV answers `pin_required`; a wrong one answers `wrong_pin`. Five wrong
PINs in a row answer `pin_wait` for 30 seconds. The remote, channel links, `state` and favorites,
including changing them, never need the PIN: a locked channel still asks for it on the TV screen, as it always does.

### Errors

```json
{"type": "error", "re": 7, "code": "wrong_pin", "message": "That PIN did not match."}
```

`code` is one of `CompanionProtocol.Errors`: `bad_request`, `not_paired`, `wrong_code`,
`code_expired`, `locked`, `pin_required`, `wrong_pin`, `pin_wait`, `invalid`, `busy`,
`unsupported`. `message` is a plain sentence the phone can show as it is. `wrong_code` also carries
`attempts_left`.

## Android TV remote library

The phone uses this to reach the TV's own remote service. It works whether Cable TV is open or not,
and is the only way to send power, volume and Home.

```kotlin
package com.dallas.cabletv.data.atvremote

/** Pairs with the TV's Android TV Remote Service on port 6467. One use per instance. */
class AtvPairing(host: String) : java.io.Closeable {
    /** Connects and asks the TV to show a 6-character code. Returns once the TV shows it. */
    suspend fun start(clientName: String)
    /** Sends the code the person typed. Returns once the TV accepts it. */
    suspend fun finish(code: String)
    override fun close()
}

/** A connection to the TV's Android TV Remote Service on port 6466, after pairing. */
class AtvRemote(host: String) : java.io.Closeable {
    val state: kotlinx.coroutines.flow.StateFlow<AtvState>
    /** Connects. Throws AtvRemoteException with NOT_PAIRED when the TV does not know this phone. */
    suspend fun connect()
    /** A short press of an Android key code, such as AtvKeys.POWER. Ignored while not connected. */
    fun sendKey(keyCode: Int)
    /** Opens an app link on the TV, such as "cabletv://live". Ignored while not connected. */
    fun launch(link: String)
    override fun close()
}

data class AtvState(
    val connected: Boolean = false,
    val poweredOn: Boolean? = null,
    val currentApp: String? = null,
    val volumeLevel: Int? = null,
    val volumeMax: Int? = null,
    val muted: Boolean? = null
)

class AtvRemoteException(val reason: Reason, message: String) : Exception(message) {
    enum class Reason { UNREACHABLE, NOT_PAIRED, BAD_CODE, PROTOCOL }
}

/** Android key codes the phone uses. The remote service takes the same numbers. */
object AtvKeys {
    const val HOME = 3; const val BACK = 4
    const val DPAD_UP = 19; const val DPAD_DOWN = 20; const val DPAD_LEFT = 21
    const val DPAD_RIGHT = 22; const val DPAD_CENTER = 23
    const val VOLUME_UP = 24; const val VOLUME_DOWN = 25; const val POWER = 26
    const val MEDIA_PLAY_PAUSE = 85; const val VOLUME_MUTE = 164
    const val INFO = 165; const val CHANNEL_UP = 166; const val CHANNEL_DOWN = 167
    const val GUIDE = 172; const val LAST_CHANNEL = 229
    /** KEYCODE_0 to KEYCODE_9 are 7 to 16. */
    fun digit(d: Int): Int = 7 + d
}
```

The library uses `CompanionIdentity.sslContext(IdentityRole.ATV_CLIENT)`, an RSA identity, because
the pairing secret is computed from both RSA public keys. The pairing code is 6 hexadecimal
characters. The first two are a check on the other four, so a mistyped code fails on the phone
before anything is sent (`BAD_CODE`).

## Phone app behaviour

- On a phone, the app opens on the last TV opened, while it is still paired, and on **My TVs**
  otherwise. Back goes to My TVs, and nothing jumps back into the TV during the same run. A
  `cabletv:` link still goes straight to the TV app as before.
- **My TVs** has **Watch on this phone** at the top, which opens the existing app, then a card for each
  paired TV, marking which are on the network now, and the TVs found on the network that are not
  paired yet. Tapping an unpaired one pairs it. A paired one opens its screen. Remove is in a card's
  menu and asks first. **Sync** and **Add by address** are at the bottom. Sync needs one paired TV.
- A TV's screen has five pages in a bar: **Remote**, **Guide**, **Search**, **Library** and **More**.
  The bar is along the bottom, or down the side on a phone held sideways. Each page keeps its scroll
  place and typing while another is open. Messages show for a moment and go away.
- **Remote**: what is playing, favorites in a row with **See all**, then the keys, all on one screen.
  Power, volume and Home need the Android TV remote, offered as **Set up** in their place until it is
  paired. The arrows, OK, Back, Guide, Info, Last, channel up and down, play/pause and the numbers
  (behind **123**) go through the Android TV remote when it is connected, because that works in every
  app, and through the companion connection otherwise. Holding an arrow, volume or channel key repeats
  it after 400 ms and then every 120 ms. Tapping a favorite opens `cabletv://channel?id=<id>`. When
  something cannot work, one line says why, with a button that fixes it: **Open Cable TV** launches
  `cabletv://live`. The phone's volume buttons change the TV's volume while this page is open and the
  Android TV remote is connected.
- **Guide**: the grid from `get_grid`. Scrolling right or down asks for the next hours, up to a day, or
  the next channels. Now, Tonight and Tomorrow jump. Tapping a channel's name tunes the TV, and
  holding it adds or removes the favorite. Tapping a programme shows its details.
- **Search**: sends `search` when typing pauses for 350 ms, from two letters. A reply to older words is
  dropped. Channels have a star that adds or removes the favorite.
- **Library**: movies or shows from `get_library`, loading more near the bottom. Posters when the TV
  sends `image`, and plain rows when it does not.
- **More**: a list of settings, each on its own page, with save buttons and the TV's messages shown
  after saving. Ask for the PIN when `pin_set` and a page needs it, and keep it in memory for that TV
  until the app closes. Typing that is not saved survives a reload of the settings. The debug log is
  the last page.
- **Sync**: pick where to copy from and where to copy to. Each list offers every paired TV and
  **This phone**. The phone can be either end, but not both. Picking
  the place the other list has swaps the two. Tick Logins, Channel customizations,
  Favorites, Parental lock and Channel lineup, then Copy. Show what the target answered. This phone
  shows when its copy was saved and which parts of its own setup will be sent. It cannot be
  copied from until it has something set up or a copy.

## Rules for all parts

- No new libraries. Kotlin 2.0, Compose BOM 2024.09.02, minSdk 26, compileSdk 34, OkHttp 4.12,
  coroutines 1.8, org.json.
- Network and disk work never runs on the main thread. Anything that touches Compose state or the
  activity runs on the main thread.
- Text people see is short, plain and calm, like the rest of the app. No em dashes.
- Comments explain behaviour in plain words, the way the existing code does.
- Pure logic goes in plain Kotlin that unit tests can run on the JVM, separate from Android calls.
