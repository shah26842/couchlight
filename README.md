# Couchlight

A TV app for Android TV and Google TV that shows your Stremio account: your library, your add-ons and where you left off.

Couchlight is a changed version of [Alder](https://github.com/aradhyas8/Alder) by aradhyas8, first changed in December 2026.
It isn't made or supported by Alder or Stremio.

## Install it on a TV

Open this address in the Downloader app:

`your-project.web.app/app`

It leads to the newest file on the [download branch](https://github.com/shah26842/couchlight/tree/download).

## What's different from Alder

Everything Couchlight does differently, by screen. "Files" are the main places in `app/src/main/java/dev/alder/`. "Conflict" says what to
keep when Alder changes the same place. How to take over a new Alder version is [below](#taking-over-changes-from-alder).

### The app itself

- **Name, icon and app ID.** Couchlight, `app.couchlight.tv`, so it installs next to Alder. The code keeps Alder's package name `dev.alder`,
  which makes merging easier.
  - Files: `app/build.gradle.kts`, `Screen.kt` (the wordmark), `ic_couchlight_mark.xml`, `drawable-nodpi/`, `app_name` and every text that said Alder.
  - Conflict: keep ours. Texts that are new in Alder need "Alder" replaced.
- **Own version numbers.** They count on from 2.1 and have nothing to do with Alder's.
  - Conflict: keep ours, in `app/build.gradle.kts` and at the top of `CHANGELOG.md`. Alder's own entries stay under them.
- **Own updates.** The app reads its newest version from `your-project.web.app/tv/latest.json` and checks the file's SHA-256 before installing it.
  Alder's releases are signed with another key and could never install over it.
  - Files: `Updates.kt`, `Http.stream` in `Http.kt`.
  - Conflict: keep our address and the SHA-256 check.
- **No crash reports.** The address is empty, which also hides "Send report".
  - Files: `Crashes.kt`.
  - Conflict: keep `ENDPOINT` empty.
- **Left out:** Alder's website, docs, branding, crash worker and GitHub workflows (`site/`, `docs/`, `branding/`, `crash-worker/`, `.github/`, `.hallmark/`).
  - Conflict: leave them out again.

### Home and Discover

- **The menu is a strip of icons on the left**, on Home and Search, instead of Alder's glass bar at the top. It opens with Left from the first
  title of a row, and shows names only while the remote is in it. Settings is at the top, Apps at the bottom.
  - Files: `SideMenu.kt`, `MainActivity.kt` (`leftToMenu`, `menuToPage`, `arrangeTabs`, every `EDGE` margin), `SearchActivity.kt`.
  - Conflict: keep our menu. New buttons in Alder's bar go into `SideMenu`.
- **Movies for you and Shows for you.** Two rows from an add-on, with names of their own. Discover opens on "For you", that add-on's full list
  with films and shows together.
  - Files: `MainActivity.kt` (`forYou`, `FOR_YOU_ALL`, the row names), `DiscoverQuery` in `Tmdb.kt`.
  - Conflict: keep `foryou` as Discover's first and default type. It takes no filters.
- **Big posters in the rows,** six across, on Home, Shows and Movies. Search and the title page keep Alder's size.
  - Files: `MainActivity.kt` (`CARD_W`, `placeRows`, `HERO_GAP`). Conflict: keep our size and check that the title block still fits above the row.
- **Continue Watching has wide cards** with the progress and the time left on the picture. A series shows its episode's own picture (`episodeStill`), or the show's when there is none or when episode pictures are blurred. The name and the caption below the card are gone. Settings has a switch back to posters (`wideContinue`).
  - Files: `MainActivity.kt` (`continueNote`, the row made with `wide = true`), `MediaCardView.note` in `Cards.kt`.
- **No genre buttons above the rows** on Shows, Movies and other catalog pages. Genres are in Discover, and the genre rows stay.
  - Files: `MainActivity.kt` (Alder's `showGenreChips`, `markChip` and `settledGenres` are gone). Conflict: leave them out.
- **Rows refresh by themselves.** Add-on rows are asked again every 15 minutes and when the app comes back after that long.
  - Files: `MainActivity.kt` (`refreshCatalogs`, `rebuildCatalogs`).
- **Continue Watching plays at once.** Hold OK for Info, another source, or to remove the title. Other rows still open the title's page.
  - Files: `MainActivity.kt` (`continueRow` and the menu for holding OK).
- **Home starts at Continue Watching.** The Home button, and OK on Home's name, go to that row's first title.
  - Files: `MainActivity.kt` (`focusStart`, `toContinue`), `HOME_PRESSED` in `Launcher.kt`.
- **Back never leaves the app.** From another page it goes Home, and on Home it stays there.
  - Files: `MainActivity.onBackPressed`.
- **The profile button opens Settings.** Alder shows a menu first. Switch profile is under Settings › Profile.
  - Files: `MainActivity.kt`, `SearchActivity.kt`.
- **Large lists open quickly.** My Couchlight and Discover build only the rows near the remote and add more while you scroll.
  - Files: `MainActivity.kt` (`GRID_AHEAD`, `loadMoreSections`, `libraryIds`).
  - Conflict: if Alder makes these grids faster in its own way, try theirs with a library of 600 titles or more before keeping ours.
- **The picture behind the rows is smaller, at the top right**, and melts into a dark colour of its own. Alder fills the screen, where the bigger
  posters would hide half of it. Discover and My Couchlight still have the full picture.
  - Files: `SceneArt.corner`, `MainActivity.kt` (`cornered`, `artLook`, `topShade`).
- **No name under the focused poster on Shows and Movies.** The length or seasons are in the title block, as on Home.
  - Files: `MainActivity.kt` (`renderHero`, `showCaption`).
- **How long an episode usually is**, in the title block of a show. It is the add-on's `runtime` for the show.
  - Files: `MainActivity.kt` (`renderHero`).

### Title pages

- **Not for me**, on films and shows. Stremio has no dislike, so each one is a hidden library item, `couchlight:not-for-me:TYPE:ID`. Marked titles
  leave the add-on rows and Discover's For you.
  - Files: `Library.kt`, `Screen.saveNotForMe`, `DetailsActivity.buildMarkButtons`, `MainActivity.kt`.
  - Conflict: never change the ID's form, because saved marks depend on it.
- **Mark as watched**, on films, and undo it.
  - Files: `Library.markTitleUnwatched`, `DetailsActivity.kt`, `MainActivity.markFilmWatched`.
- **The picture melts into a dark colour taken from the picture itself**, so the words are always readable. Alder lays black shades over it.
  - Files: `SceneArt.kt`, `DetailsActivity.kt`, `Screen.setWindowed` (`shaded = false`).

### Sources

- **A button for choosing a source**, next to Play on films and shows. Alder only has it behind holding OK on Play. It's hidden when Play is set to
  show the sources itself.
  - Files: `DetailsActivity.addWatch` (`sourcesButton`), `HeroControlFocus.SOURCES`.
- **Largest file first**, in the list and for Play. Play uses the first add-on that answers and doesn't wait for the rest. Settings › Sort sources
  brings back Alder's best match.
  - Files: `StreamsResolver.kt` (`bySize`, `rankBySize`), `StreamsActivity.kt` (`largestFirst`).
  - Conflict: take Alder's improvements to its best match, and keep Size as the default.
- **Resume uses the last source** and asks the add-ons again only when that one fails.
  - Files: `LastSource` in `StreamsResolver.kt`, `PlayerActivity.kt`.
- **Skips a debrid service's "downloading" clip.** When a source turns out to be a clip of two minutes or less, the next largest file plays, this
  time from all add-ons.
  - Files: `PlayerActivity.kt` (`placeholderClip`, `isClip`, `skipClip`), `StreamsResolver.resolve(all = …)`, `Failure.NOT_READY`.
- **More in the list:** the source that is playing now, and each source's average bitrate.
  - Files: `StreamsActivity.kt` (`samePlaying`, `averageBitrate`).
- **More size limits:** 45, 50, 55 and 60 GB.
  - Files: `SettingsActivity.kt`.

### Player

- **The title breathes while a video loads**, without buttons on top. After a skip or a slow moment, a smaller one replaces Alder's ring.
  - Files: `TitleCard.kt`, `PlayerActivity.showLoading`. `showControls` does nothing until the picture is there.
- **Intros skip by themselves**, with Undo, but never in a season's first episode. Times come from the file's chapters, then IntroDB, then
  TheIntroDB. A guess only gets a button, for 5 seconds. A known intro's button goes at the earliest end
  that any source or chapter gives (`SkipIntro.buttonEnd`). Settings › Skip intros can make it always a button, or turn it off.
  - Files: `SkipIntro.kt`, `IntroSegment.sure` in `TimelineMarkers.kt`, `PlayerActivity.kt` (the "skip intro" part).
- **Subtitle size and position in percent**, as in Stremio. They start at 60% and 3%, and also apply to picture subtitles.
  While the controls show, subtitles go to the top of the picture.
  - Files: `SubtitleLayout.kt`, `PlayerActivity.placeSubtitles`, `SettingsActivity.kt`.
  - Conflict: ours replaces Alder's Small to Extra large. Settings are saved as `subPercent` and `subOffset`, not Alder's `subSize`.
- **Subtitle timing and color in one place.** Alder also has them under the subtitle list; here they are only under Sync & Style.
  - Files: `PlayerActivity.openOptions`. Conflict: leave out the "Quick timing" card again.
- **An episode's year** is next to its season and number in the player.
  - Files: `PlayerActivity.kt` (`episodeLine`).
- **An Episodes button** beside Next episode lists the season's episodes that have aired, with their pictures. Picking one plays it.
  - Files: `PlayerActivity.kt` (`seasonEpisodes`, `openEpisodes`, `playEpisode`), `Screen.choose` (`picture`), `ic_episodes.xml`.
- **Pauses when the TV goes off** and stays paused until someone presses Play.
  - Files: `TvOff.kt`, `PlayerActivity.tvWentOff`, `PlaybackCheckpoint.stayPaused`.

### Search

- **Listens as soon as it opens.** Back leaves the keyboard.
  - Files: `SearchActivity.listen`.
- **Finds titles from a description with Gemini.** Off until the viewer enters their own key under Settings › Add-ons.
  - Files: `Gemini.kt`, `Tmdb.find`, `SearchActivity.kt` (`askGemini`), `SettingsActivity.geminiRow`.
  - Conflict: a key never goes into the code.

### The TV itself

- **Apps**, top right on Home: the TV's other apps, the Play Store and settings.
  - Files: `AppsActivity.kt`, the `queries` in `AndroidManifest.xml`.
- **Home button.** Couchlight can be the TV's home screen, and holding Home opens quick settings. Off until it is turned on in Settings › Home button.
  - Files: `Launcher.kt`, `home_service.xml`, `HomeActivity` and `HomeService` in `AndroidManifest.xml`.

### Own database

- **A second copy of the library, likes and dislikes in Firestore**, next to Stremio's. Off until someone signs in under Settings › Storage, and the
  database's rules let in one user only.
  - Files: `OwnDatabase.kt`, its calls in `Stremio.kt` and `Failures.kt`, `SettingsActivity.ownDatabaseRow`, `PhoneEntry.kt` (two boxes on the phone's page).
  - Conflict: if Alder changes how it loads or saves the library, `OwnDatabase.learn` and `OwnDatabase.save` must still see every load and save.

## Build

Needs Java 21, Gradle 9.4.1 and the Android SDK (platform 36, build-tools 36.0.0), with `sdk.dir` in `local.properties`.

    gradle assembleRelease testDebugUnitTest

If Maven Central refuses downloads, add `-I tools/mirror.gradle.kts`. Signing reads `keystore.properties`, which is never in
this repository: Android only accepts an update signed with the same key.

For each release, raise `versionCode` and `versionName` in `app/build.gradle.kts` and add the version to `CHANGELOG.md`.

## Taking over changes from Alder

This is where the two last met. Update it after each time:

| Our commit | Alder's commit |
| --- | --- |
| `0724d19` | [`ede3704`](https://github.com/aradhyas8/Alder/commit/ede3704afa51647c3652fe0db219c4caa24b01c8), 25 December 2026: version 1.4 and what came after it |

The two repositories share no history, so tell Git once per clone where they met. Then it can merge as usual, and only real conflicts are left:

    git remote add alder https://github.com/aradhyas8/Alder
    git fetch alder
    git log --oneline ede3704..alder/main          # what is new in Alder
    git replace --graft 0724d19 0724d19^ ede3704   # our commit, the one before it, Alder's commit
    git switch -c alder-update
    git merge --squash alder/main                  # undo with: git reset --hard

`--squash` keeps Alder's history, with its many pictures, out of this repository. Then:

1. Read what is new in Alder's `CHANGELOG.md` and compare it with the list above.
2. Alder changed something that isn't on the list: take Alder's version.
3. Only the surrounding code changed: take Alder's code and put our change back in.
4. **Alder changed the same behaviour as we did, or built the same feature: ask the owner which one to keep.** Say what each one does.
5. Files we left out come back as "deleted by us", or as new files in those folders: delete them again.
6. Every new text needs all 8 languages (`values` and the 7 `values-…` folders). The tests check this.
7. Run the build and the tests, update the table above and this list, and try it on a TV before releasing.

Most conflicts will be in `PlayerActivity.kt`, `MainActivity.kt`, `StreamsActivity.kt`, `StreamsResolver.kt`, `SearchActivity.kt`,
`SettingsActivity.kt`, `DetailsActivity.kt`, `Screen.kt` and the `strings.xml` files. These files are only ours and never conflict: `AppsActivity.kt`,
`Gemini.kt`, `Launcher.kt`, `OwnDatabase.kt`, `SceneArt.kt`, `SideMenu.kt`, `SkipIntro.kt`, `SubtitleLayout.kt`, `TitleCard.kt` and `TvOff.kt`.

When Couchlight itself changes, add it to the list in the same commit.

## License

[GPL-3.0](LICENSE), the same as Alder.
