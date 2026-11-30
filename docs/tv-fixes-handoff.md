# Cable TV: fix plan for coding agents

This plan comes from a manual test pass on a Google TV Streamer (ADB at `192.168.86.17:5555`, package `com.dallas.cabletv`, build 116). Each area below has a sub-agent brief. Read the whole file before starting your area, and follow the shared rules.

## Shared rules (every agent)

- Branch from `main`. Use one branch per area, named `fix/<area-slug>`. Don't push to `main`.
- Keep changes inside your area. If you must touch shared code (see "Shared files" below), keep that edit minimal and say so in the PR.
- Verify the code before you change it. The file and line numbers below are starting points from a manual test and may have moved.
- Build with `./gradlew assembleDebug`. Install on the TV with `adb -s 192.168.86.17:5555 install -r app/build/outputs/apk/debug/app-debug.apk`, then relaunch with `adb -s 192.168.86.17:5555 shell am start -n com.dallas.cabletv/.MainActivity`.
- If the TV is asleep, wake it with `adb -s 192.168.86.17:5555 shell input keyevent KEYCODE_WAKEUP`.
- Drive the remote with `adb -s 192.168.86.17:5555 shell input keyevent KEYCODE_DPAD_RIGHT` (also `_LEFT`, `_UP`, `_DOWN`, `_CENTER`, `KEYCODE_BACK`). Take screenshots with `adb exec-out screencap -p > out.png`.
- `uiautomator dump` does not work on this device, so verify with screenshots.
- Measure performance with `adb shell dumpsys gfxinfo com.dallas.cabletv reset`, then repeat the interaction, then `adb shell dumpsys gfxinfo com.dallas.cabletv`.
- Commit messages end with:
  `Co-Authored-By: Claude Haiku 5.5 <noreply@anthropic.com>`
  `Claude-Session: https://claude.ai/code/session_01H4dDYgopZFZc9SejaAdoBb`
- PR descriptions end with: `🤖 Generated with [Claude Code](https://claude.com/claude-code)`
- In the PR, list what you verified on the TV and what you could not verify.

## Shared files (coordinate edits here)

- `ui/Guide.kt`, `ui/Epg.kt`, `data/EpgCache.kt`, `data/GuideDatabase.kt`, `data/GuideSelection.kt`: used by area B and area A.
- `data/ChannelSource.kt`, `data/Lineup.kt`: used by area C.
- `ui/Settings.kt`, `ui/companion/SettingsTab.kt`: used by area F.

## Merge order

1. **Area C (naming)** lands first, because it adds a shared cleanup function that other areas use.
2. **Area B (EPG consistency)** lands next, because area A depends on the same program data.
3. Areas A, D, E, F, G, H, I, J, and K can then be rebased and merged in any order. Area J touches the same artwork code as area G, so merge G first.

---

## Area A: Guide navigation

**Problem:** On the Guide, pressing Right on a program stops at the edge of the visible time window. When the next program starts after the window, nothing happens. Left does scroll the window back in time. Reproduced on channels 1225 and 1227 with the first program running 7:00 to 9:00 PM. 16 presses did nothing.

**Chosen fix:** When focus moves to a program that is outside the visible window, scroll the time window forward so the program is visible. Left should work the same way in reverse.

**Starting points:** `ui/Guide.kt` around line 389 (KEYCODE_DPAD_RIGHT handler) and around line 1071.

**Acceptance:**
- On the Guide, from any program, Right reaches every later program on that row, including the first one after 9:00 PM. The time header slides to keep the focused program visible.
- Left reaches earlier programs and slides the window back.
- Up and Down still move between channels and keep the same time window where possible.
- Verify on the TV at 7:00 PM, 8:30 PM, and 9:45 PM (or whatever times the guide has data for).

---

## Area B: Guide and banner program consistency

**Problem:** The guide and the Home or banner showed different programs for the same channel and time. Example: channel 1225 showed "The Most Wonderful Secret" in the guide, while Home and the banner showed "Miles to Christmas", both 7:00 to 9:00 PM. Later the guide matched the banner. The cause is not yet known.

**Chosen fix:** Make the guide read from the same program source as the banner and Home, so the titles can't disagree.

**Also in this area:** The Guide's favorites filter reset from "Favorites" to "All channels" after an app restart. Persist the chosen filter (check `data/GuideSelection.kt`).

**Starting points:** `data/EpgCache.kt`, `data/GuideDatabase.kt`, `data/GuideSelection.kt`, `ui/Epg.kt`, `ui/Guide.kt`, and whatever the Home and LiveTv banner read from.

**Acceptance:**
- For a set of channels, compare the guide's "now" program with the Home card and the live banner. They match for all of them.
- Note in the PR which source you chose, and why the mismatch happened (if you can confirm it).
- The guide filter setting survives an app restart.

---

## Area C: Name cleanup (one shared rule)

**Problem:** Provider text leaks into the UI in several places:
- Channel metadata shows raw tags: `US| ENTERTAINMENT HD/RAW 60fps` appears on Home, in the live banner, and in the OK options bar.
- Movie and show titles keep prefixes in rows, search results, and the hero: `EN - Way of the Warrior Kid`, `4K-A+ - Mamma Mia!`, `NF - Patton Oswalt`. The details page already strips them, so the cleanup is inconsistent.
- A row heading shows raw tags: `Movies · APPLE+ MOVIES 4K 3840P Dolby VISION`.
- Two different rows are both named `Movies · APPLE+ MOVIES`.
- Channel names are all caps and get truncated in the guide column.

**Chosen fix:** One shared cleanup function, used everywhere. It should match what the movie details page already does for titles. Apply it to channel names, metadata lines, row headings, search results, the hero, the banner, and the OK bar. Also check the existing "Extra prefixes" and "Extra suffixes" settings (`ui/Settings.kt`, "Channel list" section) and reuse them for channel names.

**Starting points:** `data/ChannelSource.kt`, `data/Lineup.kt`, `data/JellyfinClient.kt`, `ui/Search.kt`, `ui/Home.kt`, `ui/LiveTv.kt`, and the details page code (find where it strips the `EN -` prefix and reuse that logic).

**Acceptance:**
- The same title shows the same text in the row, search results, hero, and details page.
- No `US|`, `HD/RAW`, `60fps`, `4K 3840P`, or `Dolby VISION` text appears on Home, the banner, the OK bar, the guide, or search.
- Duplicate row names are either merged or made distinct.

---

## Area D: Search input and stale results

**Problem 1:** Fast typing drops characters. `adb shell input text hallmark` produced `lk`. Typing slowly worked. The app probably runs a search on every keystroke and loses input while it's busy.

**Problem 2:** Search showed results for `lktele`. After returning from the profile popup, the same query showed "No matches for lktele".

**Chosen fix:** Queue every keystroke so none are lost. Debounce the search itself, so it runs after a short pause in typing. Re-run the search whenever the Search screen is shown, so results always match the current text.

**Starting points:** `ui/Search.kt`, specifically the `LaunchedEffect` blocks around lines 85 to 128 keyed on `q`, `index`, `catalog`, and `jellyfin`.

**Acceptance:**
- `adb shell input text hallmark` produces `hallmark` in the field. Check this with a short delay between characters and also without delay.
- Results update after a short pause, and every typed character is kept.
- Leaving the screen and coming back shows results for the current query, not "No matches".

---

## Area E: Typed channel numbers

**Problem:** On Live TV, typing digits gives no on-screen feedback. Typing 1, 2, 3 tuned to channel 1221 (GRIT) with no sign of what was typed or why.

**Chosen fix:** Show a small overlay with the typed digits, and the matched channel name, while the digits are being entered. Confirm (tune) when the user presses OK or the fourth digit is typed, or after the existing short pause.

**Starting points:** `ui/LiveTv.kt` around lines 543 to 580 (`digits`, `confirmDigits`).

**Acceptance:**
- While typing, the overlay shows the digits typed so far and the channel they match.
- If no channel matches, the overlay says so, and nothing tunes.
- Behavior after tuning is unchanged.

---

## Area F: Settings clarity and credentials

**Problem 1:** Live TV settings show the full guide URL, including `username=` and `password=`, in plain text on the screen.

**Chosen fix:** Mask username and password in every displayed URL. Show only the host, and keep the full value for editing.

**Problem 2:** Picture & sound is a list of technical toggles with no explanation: "Software video decoder", "Software audio decoder", "Audio passthrough", "Tunneled playback", "Amlogic picture fix", "Auto frame rate".

**Chosen fix:** Move device-specific or advanced toggles under an "Advanced" section. Add a one-line description under each toggle that remains on the main page.

**Starting points:** `ui/Settings.kt`, `ui/companion/SettingsTab.kt`, `data/PlayerOptions.kt`, `data/PlayerOptionsStore.kt`, and `ui/PlayerSetup.kt` for the toggle list.

**Acceptance:**
- No password or username appears on any Settings screen, including the Live TV Guide URL and Server rows.
- Every toggle on the Picture & sound page has a short description, and advanced ones are under Advanced.
- Toggling each setting still changes playback behavior.

---

## Area G: Movies & Shows tiles

**Problem:** The "Next up" tile on Movies & Shows has no title or episode label. The Continue watching cards show "Family Guy, S7 E2". The Next up tile shows only a poster.

**Chosen fix:** Show the title and the episode label (for example `Family Guy`, `S7 E2`) under the Next up tile, the same way Continue watching does.

**Also:** Continue watching shows `Ann Droid, S1 E1 · Episode 1`, which repeats the episode number. Remove the duplicate.

**Starting points:** Find the Movies & Shows screen (grep for "Next up" and "Continue watching" in `app/src/main/java`), and the card composable it uses.

**Acceptance:**
- Every tile on Movies & Shows shows a title. Episode tiles show the season and episode.
- No repeated episode labels.

---

## Area H: Performance (jank and GC)

**Problem:** Frames are janky across the app. Measured on the TV:
- Guide navigation: 19% of frames janky, 90th percentile 73 ms, 99th percentile 150 ms.
- Movies & Shows navigation: 14% janky, 99th percentile 300 ms.
- Home navigation: 16% janky, 99th percentile 250 ms.
- The median frame is about 8 to 10 ms, so the problem is bursts, not steady slowness.
- The logs show `Number Slow UI thread` in each run, and the heap grows to about 118 MB, with GC pauses up to 46 ms and concurrent GC totals up to about 1 second.

**Chosen fix:** Profile first, then fix the top causes. Likely causes to check (not confirmed):
- Work done on the UI thread when focus changes (for example loading program details, images, or EPG queries per focus event).
- Allocation churn from building lists or images on every recomposition.
- Images decoded at a larger size than they are shown.

**Steps:**
1. Capture a Perfetto or Android Studio CPU trace while doing the Guide sweep. Identify the top UI-thread work.
2. Fix the top two or three causes. Keep each fix small and measurable.
3. Re-run the gfxinfo measurements.

**Acceptance:**
- Guide, Movies & Shows, and Home each show janky frames under 5% in the same sweep, and 99th-percentile frame under 32 ms.
- Heap stays under about 80 MB during the same sweep.
- Report before and after numbers in the PR.

Coordinate with area A. Don't change the guide's focus logic in this area, only the work it does.

---

## Area I: Channel list preview

**Decision:** The channel list preview follows the highlighted channel. Moving focus changes the preview to that channel, so the list always matches the picture.

**Starting points:** `ui/LiveTv.kt` (channel list overlay) and the player code it calls to switch the preview.

**Acceptance:** Moving up and down the channel list changes the preview to the highlighted channel. Pressing OK tunes to that channel. Pressing Back returns to the channel that was playing before the list opened.

---

## Area J: Parental blur for artwork

**Decision:** When a parental lock is set, artwork for flagged or adult-rated titles is blurred until the PIN is entered. Artwork is shown normally when no lock is set.

**Starting points:** `data/ParentalStore` or wherever the parental lock settings live (grep for "Parental lock" and "PIN"), the Movies & Shows tile composable, the details page hero, and the Search results. Flagged content needs a rating or category source. If the provider and Jellyfin give no rating, use the group or category name (for example a category containing "adult" or "XXX") as the flag, and say so in the PR.

**Acceptance:** With a lock set, a flagged tile and the details hero are blurred. Entering the correct PIN removes the blur for the session. With no lock, artwork is unchanged. The PR lists which fields are used as the flag.

---

## Area K: Features not covered in the first pass

**Decision:** Test and fix these features too:
- Two channels (side-by-side picture, sound on the selected side)
- Record (start, scheduled reminder, stop in Recordings)
- Audio and captions (track switching, captions size and background)
- Locked channels and the PIN pad (including the 30-second lockout after five wrong PINs)
- Refresh guide
- Phone companion (show the code, pair, the remote and guide on the phone)
- Pause and Back to live in live TV

**Starting points:** `ui/LiveTv.kt`, `ui/Guide.kt`, `ui/Settings.kt` (Recordings), `ui/PlayerSetup.kt`, `ui/companion/`, `data/PhoneSignInServer.kt`. The README describes the intended behavior of each.

**Steps:** For each feature, follow the README description, test on the TV, and fix anything that differs. Record the result in the PR: works, fixed, or not fixable with a reason.

**Acceptance:** Every feature in the list has a recorded result. Every failure is fixed or has a written reason.

## Reporting

Each sub-agent ends with a short report in its PR:
- What it changed (file and function).
- What it verified on the TV, with screenshot file names.
- What it could not verify.
- Any decision it made that differs from this plan, and why.
