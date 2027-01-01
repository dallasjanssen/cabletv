# Cable TV

A personal, sideloaded Android and Android TV app that pulls together:

- **Live TV** from an Xtream Codes login, an M3U playlist, a Stalker / Ministra portal, or all of them together
- **Program guide** from the login, from a playlist, or from a guide link you paste in Settings, about two days ahead and two days behind
- **On Demand** from your Jellyfin server and from the provider's movie and show categories

It opens straight into live TV on the last channel you watched. Menus sit on top of the picture, so the channel keeps playing behind Home and in a corner of the guide. Back from live TV opens Home, and Back again leaves the app. Keep watching on Home returns to the picture. Pressing the remote's Home button stops the picture and lets go of the provider connection; it starts again when you come back.

The screens are laid out for Android TV's 960 by 540 grid, with one typeface (Figtree), a dark low-glare background, and one focus style: whatever is selected turns white. Everything works with only the arrows, OK and Back. Channel and number keys are shortcuts for remotes that have them.

## Screens

- **Live TV**: up and down change channel. OK opens a bar with Guide, Home, Search, Channel list, Favorite, Pause, Watch from the start, Record, Two channels, and Audio and captions. Choosing a caption track turns captions on, including a track that has no language code. Subtitle size and background (outline or black box) are set here for movies and shows. Off turns them off. Left opens the channel list while you are at the live edge. After a pause, Left and Right move inside the few minutes already buffered, and a badge shows while you are paused or behind live. A replay can be paused and skipped; Back returns from the replay to the live channel, and a replay that reaches its end returns there by itself. Playlist catch-up uses the tags in the M3U. Up and down skip locked channels. A locked channel says so on screen, and OK asks for the PIN. When the channels do not load, Try again and Settings are on screen.
- **Home**: what is on now, with Keep watching and Guide buttons, then rows for favorite and recent channels, half-watched titles, the next episode of shows you follow (Next up), and new movies and shows.
- **Guide**: a time grid covering tomorrow and the recent past, with a line for now, details of the highlighted show, and a preview of the channel playing. Above the grid, beside the category, Now, Tonight (7:00 PM, dimmed once that has passed) and Tomorrow (this time tomorrow) jump the grid and keep the highlight on the same channel; Down goes back to the grid at that time. Fast-forward and rewind jump 3 hours. Refresh guide, at the end of the same row, downloads the listings again. Left from the show on now goes to the channel name, and Left again opens the categories. On a channel with an archive, holding Left walks back into earlier shows instead. From a later show, Left steps back toward now. The grid follows the highlighted category; OK or Right keeps it, and Back puts the old one back. Holding OK on a category pins it under Favorites, Recently watched and All channels, or unpins it; the channel list has the same categories and pins, and each profile keeps its own. Up from the top channel reaches the row of buttons above the grid. OK on a channel name offers Watch now and Favorite. OK on a show that has not started yet offers a reminder or a recording. OK on the show on now offers Watch now and, when the channel keeps an archive, Watch from the start. OK on a show that has ended plays it from the start. A channel with no listings goes straight back to its name with Left.
- **Movies & Shows**: provider categories and Jellyfin genres, plus continue and recently added. A title opens a details page with the plot and year when the provider sends them. Jellyfin titles can be marked watched or unwatched there, and a show's page marks the season on screen. On Jellyfin titles the seek bar shows thumbnails when the server has made them, and a skip button appears for intros, credits, recaps, previews and commercials when the server marks those parts. Settings, Movies & Shows sets each one to show a button, skip by itself or do nothing. Subtitle files kept beside the video are listed with the ones inside it. Speed and Chapters are next to Audio and captions. The next episode waits ten seconds and can be cancelled. Each profile can have its own Jellyfin login, so continue watching is not shared.
- **Search**: an on-screen keyboard with results beside it, for channels, shows on now or later, movies and series. Accents and punctuation are ignored, so "tele" finds "Télé". A row of symbol keys sits under the letters. Holding OK on a channel, or pressing and holding it on a touch screen, adds it to favorites or removes it.
- **Two channels**: two pictures side by side. Left and right pick a picture, and only that one plays sound. Up and down change its channel. Locked channels are skipped.
- **Settings**: phone setup, live TV (including a Guide URL and subscription expiry), Jellyfin, channel list, profiles, parental lock, recordings, Home Assistant, backup and restore, and updates. The phone setup page can edit live/library logins, channel customizations, the Home Assistant webhook, and download or upload a backup file. Hidden channels belong to the profile. Locked groups need the PIN before they play; movie and show categories can be locked too. After five wrong PINs, the PIN pad waits 30 seconds. Each section saves by itself, and leaving with unsaved typing says so. A running recording can be stopped in Recordings.
- **First launch**: with nothing set up, the app opens on a QR code. Focus starts on New code.
- **On a phone**: the app opens on My TVs, a remote and settings companion for your TVs. See Phone companion below.

## Casting from a phone

In the phone's live TV player, the Cast button at the top sends the channel to a TV with Chromecast built in, which does not need Cable TV installed. The TV plays the stream itself, the phone changes channels, and **Stop casting** brings the picture back. The phone needs Google Play services and the same network as the TV.

Movies and shows have the same button. Playback moves to the TV at the same spot, keeps your place and reports to Jellyfin, and **Stop casting** carries on where the TV was. Jellyfin titles are sent as HLS, so the server converts formats the TV cannot play, which needs transcoding allowed for your user. The TV has to reach the Jellyfin address itself. Provider titles are sent as they are: MP4 plays, MKV depends on the TV, and AVI cannot be cast. The next episode follows by itself, also with the phone locked, because the TV is given the next ten ahead of time. The phone marks what was watched when you open the app again.

A live channel casts when its stream is HLS (`.m3u8`) and the provider lets the receiver fetch it. Raw `.ts` streams cannot be cast, and the sleep timer does not stop a cast.

## Remote and keyboard controls

| Action | Remote |
| --- | --- |
| Change channel | Up / down, or CH+ / CH- |
| Previous channel | Last |
| Everything you can do while watching | OK |
| Channel list | Left, while the channel is live |
| Rewind a few minutes | Pause, then Left. Right moves forward. Back to live is in the OK bar |
| Jump to a channel | Type the number (up to 4 digits), in live TV or anywhere on the guide. OK tunes straight away |
| Jump 3 hours on the guide | Fast-forward / rewind |
| Home, while watching | Back |
| Leave the app | Back again, from Home |
| Skip in a replay | Left 10 seconds, right 30 seconds |
| Pause a replay | Play / pause. OK opens the options, which include Pause |
| Skip 10 seconds in a movie | Left / right |
| Pause a movie | OK, or play / pause |

## Build and install (Android Studio)

1. Install Android Studio (Koala or newer).
2. Open the `CableTV` folder. Let Gradle sync finish. Accept any prompt to create the Gradle wrapper.
3. Phone: pick your phone at the top and press Run.
4. Android TV: build the APK with **Build > Build Bundle(s) / APK(s) > Build APK(s)**. The file is at `app/build/outputs/apk/debug/app-debug.apk`.

When the app opens, on a TV or a phone, and a newer build is out, it offers it on screen with Install now and Later. Later puts it away until the app is opened again an hour or more later. The app looks at most once an hour, and Settings, Updates can always check by hand.

In-app updates only work with the release build: the `cabletv-release-apk` artifact from the CI run, or the APK attached to a GitHub release. A debug build is signed with a different key, so Android will not install a release update over it. Use the debug build for development.

### Installing on the TV

1. On the TV, open **Settings > Device Preferences > About** (or **System > About** on some models) and select **Build** seven times to unlock Developer options.
2. Open **Developer options** and turn on **USB debugging** or **Network debugging** (ADB).
3. Note the TV's IP address under **Settings > Network**.
4. On your computer, with Android platform tools installed:

```
adb connect 192.168.1.50:5555
adb install -r app-debug.apk
```

Replace the IP with your TV's address. Accept the debugging prompt on the TV the first time.

## Google Home and Home Assistant

### What is playing

The app tells Android what is on screen: the channel, the show from the guide, and the channel logo, or the movie or episode with its poster. Google Home, the Google TV Now Playing panel and "Hey Google, pause" can see it and pause it. Next and previous change channel. It stops as soon as the app leaves the screen, so nothing can start playing in the background.

### Turning on a channel

The app opens these links, and starts if it is closed:

| Link | Opens |
| --- | --- |
| `cabletv://channel/12` | Channel number 12 |
| `cabletv://channel/ESPN` | The channel named ESPN. Case, accents and punctuation are ignored, and "ESPN" finds "ESPN HD" before "ESPN2" |
| `cabletv://channel?name=ESPN`, `?number=12`, `?id=1234` | The same, written as a query. In a query, write a plus sign as `%2B` |
| `cabletv://live` | Live TV on the last channel |

A locked channel still asks for the PIN. A channel that is hidden or not in the list shows a message instead.

From Home Assistant, use the Android TV Remote integration for the Google TV box. This script turns the TV on if needed and changes the channel:

```yaml
alias: Watch channel
mode: restart
fields:
  tv:
    name: TV
    required: true
    selector:
      entity:
        filter:
          - domain: remote
            integration: androidtv_remote
  channel:
    name: Channel number or name
    required: true
    selector:
      text:
sequence:
  - action: remote.turn_on
    target:
      entity_id: "{{ tv }}"
    data:
      activity: "cabletv://channel/{{ channel | string | trim | urlencode }}"
```

From a computer: `adb shell am start -a android.intent.action.VIEW -d "cabletv://channel/12"`

### Telling Home Assistant what is playing

Make a webhook in Home Assistant, then paste its URL in Settings, Home Assistant on the TV, or in the phone setup page. Send test checks that Home Assistant answers. Give each TV its own webhook ID.

The TV sends a JSON message when the channel, show or pause state changes, and when it leaves the screen:

```json
{"event": "now_playing", "device": "Living Room TV", "state": "playing", "kind": "live", "title": "SportsCenter",
 "channel": "ESPN", "channel_number": 206, "channel_id": "1234",
 "start": "2026-11-24T18:00:00Z", "end": "2026-11-24T19:00:00Z", "image": "http://..."}
```

`state` is `playing`, `paused` or `idle`. `kind` is `live`, `replay`, `movie` or `episode`. Movies and episodes send `series`, `season`, `episode` and `year` instead of the channel fields. `device` is the TV's name from its own settings, under About, Device name. Fields with nothing to say are left out, and `idle` sends only `event`, `device` and `state`.

Once the channels load, and whenever a favorite changes, the TV also sends its favorites: those of every profile on that TV, leaving out hidden channels, sorted by channel number. Home Assistant can keep one list per TV and combine them.

```json
{"event": "favorites", "device": "Living Room TV",
 "favorites": [{"name": "NBC", "number": 12}, {"name": "ESPN", "number": 206}]}
```

This sensor, in `configuration.yaml`, keeps the latest message for one TV:

```yaml
template:
  - triggers:
      - trigger: webhook
        webhook_id: cable-tv-living-room
        allowed_methods:
          - POST
        local_only: true
    sensor:
      - name: Living Room Cable TV
        unique_id: cable_tv_living_room
        icon: mdi:television-classic
        state: "{{ trigger.json.state }}"
        attributes:
          kind: "{{ trigger.json.kind | default(none) }}"
          title: "{{ trigger.json.title | default(none) }}"
          channel: "{{ trigger.json.channel | default(none) }}"
          channel_number: "{{ trigger.json.channel_number | default(none) }}"
          series: "{{ trigger.json.series | default(none) }}"
          start: "{{ trigger.json.start | default(none) }}"
          end: "{{ trigger.json.end | default(none) }}"
          image: "{{ trigger.json.image | default(none) }}"
```

The TV's webhook URL is then `http://<home assistant address>:8123/api/webhook/cable-tv-living-room`.

## Phone companion

On a phone, Cable TV opens on the last TV you used, or on **My TVs**, instead of live TV. Back goes to My TVs. A `cabletv:` link still opens the TV app straight away, and **Watch on this phone** opens it too.

- **Pairing**: open Cable TV on the TV, then on the phone tap the TV under the ones found on your network. The TV shows **Pair a phone** with a 6-digit code to type on the phone. The TV lists paired phones in Settings, Set up with your phone, with Remove. A TV that discovery does not find can be added by address (port 8766).
- **Remote**: what is playing, your favorites, the D-pad and OK, Back, Guide, Info, Last, channel up and down, play/pause and a number pad behind **123**. Hold an arrow, volume or channel key to repeat it. It works while Cable TV is on the TV screen.
- **Power and volume**: **Set up** on the remote pairs the phone with the TV's own Android TV remote, using a 6-character code the TV shows. Then power, volume and Home work, the keys work in any app, the phone's volume buttons change the TV's volume while the remote is on screen, and **Open Cable TV** starts the app when it is closed.
- **Guide, Search and Library**: browse on the phone while the TV keeps playing. Tap a channel to tune the TV, or a movie or show to open it there. The star beside a channel in Search, or a hold on its name in the Guide, adds or removes a favorite.
- **More**: the TV's live TV login, guide link, Jellyfin sign in, channel list, channel lineup and Home Assistant webhook, typed on the phone, a copy of the TV's setup kept on the phone, and the TV's debug log. The phone asks for the TV's PIN when it has one.
- **Sync**: copies logins, channel customizations, favorites and the parental lock from one TV to another, with a box for each. The webhook, last channel, recents, resume points and paired phones stay with each TV. This phone can be either end: it sends whatever was changed on the phone itself, and the rest from the last copy it took from a TV.

The connection is encrypted. Pairing ties the phone and the TV to each other's certificate, so neither talks to anything else in its place, and logins only travel over that paired connection. The protocol is in [docs/companion-protocol.md](docs/companion-protocol.md), and how it was built and checked is in [docs/companion-build-log.md](docs/companion-build-log.md).

## Security notes

- Credentials are stored with AES-256 encryption through Android's EncryptedSharedPreferences.
- The Jellyfin password is used once to sign in and is not stored. The app keeps the access token only.
- Nothing secret belongs in source files. Do not commit real credentials to a repository.
- The Home Assistant webhook URL is stored with the other settings. Anyone with it can write to that webhook, so treat it like a password. A webhook with `local_only: true` only accepts messages from your home network.

## Known limits (v1)

- Jellyfin sends a file as it is when the TV can play it, and converts only what the TV cannot, such as DTS sound with no receiver for it. That needs transcoding allowed for your user on the server. Without it, such a title fails or plays with no sound. Provider titles are always played as they are.
- Each TV signs in to Jellyfin as its own device. TVs set up with Sync share one sign in, so signing in again on the TV it came from signs the others out.
- Auto frame rate for movies and shows needs the file to say its frame rate. Provider MKV files often do not.
- Channels with no listings in the XMLTV feed fall back to the provider's now and next listing.
- A playlist can name its guide with `url-tvg`. A provider that gives you a separate EPG address goes in Settings, Live TV, Guide URL. Refresh guide, on the Guide screen and in Settings, Live TV, downloads those listings again. The app also downloads them about once an hour. The listings are kept on the device, so after the app has been closed the guide shows them straight away; when they are less than an hour old the app waits before downloading again. A gzip file is read as well as plain XML. Xtream, a playlist and a Stalker portal can all be saved at once. The guide matches a channel by its id, the same id the playlist calls `tvg-id`, ignoring case and punctuation. When that id has nothing on now, the channel name is tried against the guide's display name, and an Xtream login also uses the provider's now and next.
- Recordings can be stopped from the notification and from Settings, Recordings. The phone sign-in code expires after 10 minutes and locks after 10 wrong codes. Press New code to get another.
- Recordings are one at a time. A future recording starts only while the app is still open. Pausing live TV only reaches what the player has already buffered: up to three minutes, and less on TVs with little memory.
- Two channels at once uses two provider connections. A login that allows one stream will refuse one of them.

## Credits

The Figtree typeface is by The Figtree Project Authors, under the SIL Open Font License. The license ships in the app at `assets/licenses/Figtree-OFL.txt`.
