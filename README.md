# Couchlight

A TV app for Android TV and Google TV that shows your Stremio account: your library, your add-ons and where you left off.

Couchlight is a changed version of [Alder](https://github.com/aradhyas8/Alder) by aradhyas8, first changed in December 2026.
It isn't made or supported by Alder or Stremio.

- [Install it on a TV](#install-it-on-a-tv)
- [What's different from Alder](#whats-different-from-alder)
- [Optional: your own database (Firebase)](#optional-your-own-database-firebase)
- [Optional: search with Gemini](#optional-search-with-gemini)
- [Build](#build)
- [Taking over changes from Alder](#taking-over-changes-from-alder)

## Install it on a TV

Download the newest version on the TV and open the file:

`https://github.com/shah26842/couchlight/raw/download/couchlight.apk`

After that, Couchlight updates itself: **Settings › About › Updates**.

## What's different from Alder

### The app itself

- Its own name, icon and app ID, so it installs next to Alder.
- Its own version numbers, and updates from this repository. Each update is checked against its SHA-256 before it installs.
- No crash reports are sent.
- Alder's website, docs, branding and workflows are left out.

### Home and Discover

- A menu of slim icons on the left, instead of a bar at the top. OK on a name opens the page and closes the menu. Its pages are in the middle of the screen: Search, Discover, My library, Home, Movies and Shows. The profile, with Settings, is at the bottom. The clock is at the top right on every page and in the player (with the end time below it), always in 24-hour style. Over a picture, a little of the page's colour follows the shape of its digits.
- No logo beside the player's controls.
- A Home of its own. Continue Watching fills the screen with the picture of the title in use, over small posters. The one in use is a ticket in the colour of its poster, over the episode's own picture, or another one of the film's than the one that fills the screen. It says where you stopped, or how long the next episode is. The line at the top left changes each time.
- Catalogs named Popular and Trending are one row, "Popular and trending", which takes a title from each in turn and shows it once.
- A show with new episodes comes back to Continue Watching by itself, behind the title watched last, with "New season" or "3 new" below its poster. The three that came out last are up front, and the others stand further along by their day. Hold OK to hide one until its next season. The index of the library knows them, so Home shows them as it opens.
- The apps on the TV are circles beside the clock, five at a time, one Up from Continue Watching. While the remote is there, the rest of the page is darker, and the app in use has the colour of its icon.
- Every other row on Home has the whole screen: one title large, with its poster and its story, and the next two beside it as tall slices, cut from a poster without words where a face is. The next picture opens from its tile and slides in with the others. A row ends at its last title, which takes the place of the slices. The poster of the title before comes out from behind the open one's. When the wide picture shows the same as the poster, another one of the title takes its place.
- A page opens with the picture you were just looking at, from memory: the info page, the player and the list of sources never start black while theirs is on its way. The logo grows into its place, the buttons spread out from behind Play, and the story and the episodes open over the same picture, out of focus. On Home, the tiles make room first.
- A title you've watched has a check mark on every page: a film once, a show with every episode that's out.
- Home's rows are pages, one below the other: Up and Down move the whole page, and the name of the next row goes from the foot of one to the top of the other.
- **Classic** in **Settings › Profile › Home view** brings back the rows of posters. There, Continue Watching shows wide cards with the episode's own picture, or posters if you choose them.
- Bigger posters, six across, on Shows, Movies and the classic Home.
- Continue Watching plays at once. Hold OK for more choices.
- The picture behind the rows sits at the top right and fades into a dark colour of its own.
- The length, the seasons and the usual episode length are under the title, not under the posters.
- No genre buttons above the rows. Genres are in Discover.
- Discover is a wall of wide pictures with the titles' logos. The one in use opens larger, with its facts and story, and the others in its row make room. The line above it is a sentence that is the filter: Up makes it large, OK opens a word, and Up and Down turn it through its choices while the wall changes below.
- My library starts with new episodes, then what's going on and what isn't started, up to what is watched, in ever smaller posters. The one in use is a little larger, in a thin light frame. A small index of the library is kept on the TV, so a large one opens at once. The line at the foot says where you are in the title. It has a sentence of its own for movies or shows, genre, year and order.
- Rows refresh by themselves every 15 minutes.
- Removing a title from Continue Watching keeps your place in the row. What you hide is saved in your Stremio account, so another TV hides it too.
- Rows of posters show a strip of the previous title at the left and of the next one at the right.
- From another app, the Home button brings Couchlight back where it was left. In Couchlight it goes to the first title in Continue Watching, and the apps start over. Back never leaves the app.
- A title removed from Continue Watching shrinks away, and the next ones slide into its place.
- The profile button opens Settings.
- Large lists open quickly, because only the rows near the remote are built.
- **For you lists.** If an add-on has a list called "For you", it gets rows on Home. If that list needs an option to be chosen, Discover opens
  on it. Without such an add-on, nothing of this shows. No such add-on is part of this repository.

### Title pages

- Like and Not for me. A heart from Stremio counts as a like.
- What you watch goes into My library by itself: a film once it counts as watched, a show from its first watched episode. Not for me keeps a title out, or takes it out, and it leaves Continue Watching too.
- Mark a film, one episode or a whole show as watched, and undo it.
- Seasons lie under each other, and the open one is a row of episode cards. Each card has the colour of its own picture, and the one in use opens wide, with the story. Up and Down go through the seasons, Left and Right through the episodes. An episode without a picture gets a colour and its number.
- A title's page has parts above each other. On the one that opens first are the logo and the buttons, over stills from the film that glide by and melt into each other. Up opens the story and the cast, Down a show's episodes or More like this for a film. A show has More like this above the story. Lines at the right edge show which part you're on.
- Play and Resume name the season and episode that they open, and say when it ends. Beside them is the trailer, or Start over once a title is half watched.
- One line says what the title is, with dots between: certificate, year, seasons, the length (a show's is its usual episode's), genres and the rating beside a star.
- The story page has the whole story, the rating, what the title has won and the faces of the cast.
- Watched episodes have a check mark, and each season shows how many are watched. Hold OK on an episode for the source and for marking it, the ones before it or its season as watched.
- More like this is one row of large posters under the title's name. The one in use opens wide, with its logo, facts and story, over its own picture out of focus. The way there shows once the first three titles have their pictures.
- OK on a face shows what they played in or directed, year by year. Each year is a picture from top to bottom. The open one stays in place and melts into the next, and only the years beside it move. Talk shows and appearances as themselves are left out, and a guest role counts from the year of the episode they are in.
- A button to choose a source.
- The selected button widens and shows its name.
- The picture melts into a dark colour taken from it where the text is, so the text stays readable.

### Sources

- The largest file comes first, within your size limit, which goes up to 60 GB. A setting brings back Alder's best match.
- Play uses the first add-on that answers. Resume uses the source from last time.
- A debrid service's short "downloading" clip is skipped, and the next largest file plays.
- The list shows which source is playing and each source's average bitrate.

### Player

- The title breathes on the screen while a video loads, without the name of the source.
- Intros skip by themselves, with Undo, except in a season's first episode.
- Text subtitles always use the viewer's style, not the file's, and come before Blu-ray's picture subtitles.
- Subtitle size and position in percent of the screen, the same for every film. Picture subtitles are scaled to match. Lines that a file gives apart for the same moment are stacked. Subtitles move to the top while the controls show.
- An Episodes button with pictures, and the episode's year.
- Only two labels, after a dot: the resolution, and the video and audio format.
- Play in the middle, for a show between Episodes and Next, Like, then Not for me, at the right end, the other buttons at the left end, without separators. To start over, there is a button on the title's page.
- In Audio & subtitles only the remote's place is filled in: a line marks the open tab, a dot the active choice. The remote stays in that window, and the controls stay hidden behind it.
- Like and Not for me, instead of playback speed and info.
- Playback pauses when the TV goes off or you go to another app, and waits for you to press Play.

### Search and the TV itself

- In Search, press OK and talk. It listens on the page itself, or in Google's own window if the TV doesn't allow that.
- A switch at the top goes from speaking to typing. The keyboard fills in the title while you type and lights the letters that come next.
- Search asks every add-on that offers search, and needs none in particular. Names appear from the first letter, helped by a list of about 1,100 well-known movies and shows from TMDB that the TV keeps and renews every week. An add-on that takes long is left out while you type and asked for the results.
- Search shows a row of movies and a row of shows, from all add-ons together, each title once. What an add-on finds in a search of its own for anime is in there too. Titles without a poster come last. A check mark is on the films you watched and the shows of which you watched every episode that is out.
- Back from the results opens the menu and leaves them as they are.
- With your own key, Gemini finds titles from a description. A coloured spark beside your words shows that it did; a magnifying glass is the normal search. The tile at the end of each row asks it for up to 20 more. Without it, Search shows titles like the one you name, or of the genre you ask for.
- Home shows the apps you installed on the TV, in circles, then the TV's own home screen, the Play Store, the TV's settings and quick settings. Apps that came with the TV aren't listed. Hold OK on one to move it left or right or see its info. In the classic Home they are a row above the first one, with the colour of the app in use behind it.
- Couchlight can take over the TV's Home button. This is off until you turn it on.
- A button of your choice on the remote can open Search from any app, and pressing it again starts the microphone. Google TV keeps some buttons for itself, such as the one for Gemini on many remotes. This is off until you choose a button.

### Your own database

- A second copy of your library, likes, dislikes and hidden titles in your own Firestore database. This is off until you sign in.

## Optional: your own database (Firebase)

Couchlight can keep a copy of what you watch, like and dislike in a Firebase project of your own, next to Stremio's. Nothing is sent anywhere
until you set this up, and this app has no Firebase project built in. The free Spark plan is enough for one person.

1. **Create a project** in the [Firebase console](https://console.firebase.google.com). Google Analytics isn't needed.
2. **Turn on sign-in.** Open **Authentication › Sign-in method** and enable **Email/Password**.
3. **Add yourself.** Under **Authentication › Users**, choose **Add user** and enter an email and a strong password. Then copy the **User UID** from the list.
4. **Create the database.** Open **Firestore Database**, choose **Create database**, keep the ID `(default)` and start in production mode.
5. **Let only yourself in.** Under **Firestore Database › Rules**, paste this with your own User UID and choose **Publish**:

   ```
   rules_version = '2';
   service cloud.firestore {
     match /databases/{database}/documents {
       match /users/{uid}/{document=**} {
         allow read, write: if request.auth != null
                            && request.auth.uid == uid
                            && uid == 'YOUR-USER-UID';
       }
     }
   }
   ```

   Everything that no rule mentions stays closed.
6. **Find the Web API key.** Open **Project settings › General**. If no key is shown, add a web app under **Your apps** and copy `apiKey` from its config.
7. **Sign in on the TV.** Open **Settings › Storage › My own database** and scan the code with a phone on the same Wi-Fi. Enter the Web API key,
   your email and your password.

The TV then copies your library and keeps both places up to date. The Web API key only names your project; the rules and your password protect the
data. The TV keeps a session, not your password. You can change the password or sign out in the same place.

## Optional: search with Gemini

1. Open [Google AI Studio's API keys page](https://aistudio.google.com/apikey) and accept the terms.
2. Copy the key it made for you, or choose **Create API key**.
3. On the TV, open **Settings › Add-ons › Gemini in Search** and enter the key with your phone.

The key stays on the TV. Google gets the words you search for, not what you watch. The free tier has a daily limit, and Google's terms decide what
it may be used for. A search takes one request, and up to three when Gemini is slow or busy. So does each press of More movies or More shows, which
also sends the titles that Gemini found for that search. The TV keeps each answer for a week, so the same search again takes none. At the limit, or
when Gemini doesn't answer, Search says so and shows the closest titles it finds by itself. After a refusal, such as at the limit, it leaves Gemini
alone for a minute up to half an hour.

## Build

Needs Java 21, Gradle 9.4.1 and the Android SDK (platform 36, build-tools 36.0.0), with `sdk.dir` in `local.properties`.

    gradle assembleRelease testDebugUnitTest

If Maven Central refuses downloads, add `-I tools/mirror.gradle.kts`. Signing reads `keystore.properties`, which is never in
this repository: Android only accepts an update signed with the same key. Building your own version? Use your own key, app ID and update address.

## Taking over changes from Alder

This is where the two last met. Update it after each time:

| Our commit | Alder's commit |
| --- | --- |
| `93fdae0` | [`ede3704`](https://github.com/aradhyas8/Alder/commit/ede3704afa51647c3652fe0db219c4caa24b01c8), 25 December 2026: version 1.4 and what came after it |

The two repositories share no history, so tell Git once per clone where they met. Then it can merge as usual, and only real conflicts are left:

    git remote add alder https://github.com/aradhyas8/Alder
    git fetch alder
    git log --oneline ede3704..alder/main          # what is new in Alder
    git replace --graft 93fdae0 93fdae0^ ede3704   # our commit, the one before it, Alder's commit
    git switch -c alder-update
    git merge --squash alder/main                  # undo with: git reset --hard

1. Compare what is new in Alder's `CHANGELOG.md` with the list above.
2. Alder changed something that isn't on the list: take Alder's version.
3. Only the surrounding code changed: take Alder's code and put our change back in.
4. **Alder changed the same behaviour as we did, or built the same feature: ask the owner which one to keep.**
5. Leave out what we left out, and give every new text all 8 languages.
6. Run the build and the tests, and update the table and the list above.

When Couchlight itself changes, add it to the list in the same commit.

## License

[GPL-3.0](LICENSE), the same as Alder.
