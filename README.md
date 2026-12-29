# Couchlight

A TV app for Android TV and Google TV that shows your Stremio account: your library, your add-ons and where you left off.

![Home](docs/screenshots/home.jpg)

Couchlight began in December 2026 as a fork of [Alder](https://github.com/aradhyas8/Alder) by aradhyas8. So much has changed since then that it's
now a project of its own. It isn't made or supported by Stremio.

- [Install it on a TV](#install-it-on-a-tv)
- [What it does](#what-it-does)
- [Optional: your own database (Firebase)](#optional-your-own-database-firebase)
- [Optional: search with Gemini](#optional-search-with-gemini)
- [Build](#build)

## Install it on a TV

Download the newest version on the TV and open the file:

`https://github.com/shah26842/couchlight/raw/download/couchlight.apk`

After that, Couchlight updates itself: **Settings › About › Updates**.

## What it does

**[FEATURES.md](FEATURES.md) has everything, page by page, with pictures.** In short:

- **Home** fills the screen with what you're watching. Shows with new episodes come back by themselves, new movies come up once there's a good source, and your apps are one press away.
- **A title's page** has its stills, its story and cast, its episodes in color, and more like it.
- **Discover** is a wall of pictures with a sentence as its filter.
- **My library** goes from new episodes to what you've watched.
- **Search** listens or fills in the title as you type, in every add-on that offers search. With your own Gemini key, you can describe what you want.
- **The player** skips intros, keeps your subtitles the same in every film, and says when it ends.
- **Your marks** are saved in your Stremio account: likes, Not for me, watched and hidden titles.
- **Your own database** keeps a second copy of all that, and brings your settings back on another TV.

| | |
| --- | --- |
| ![A title's page](docs/screenshots/title-film.jpg) | ![Episodes](docs/screenshots/episodes.jpg) |
| ![Discover](docs/screenshots/discover.jpg) | ![Search](docs/screenshots/search-results.jpg) |

## Optional: your own database (Firebase)

Couchlight can keep a copy of what you watch and mark, and of your settings and API keys, in a Firebase project of your own. Nothing is sent
anywhere until you set this up, and this app has no Firebase project built in. The free Spark plan is enough for one person.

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

Everything is stored under the user you sign in with:

| In Firestore | What it is |
| --- | --- |
| `users/{your User UID}/titles` | Your library: where you stopped, what you've watched, Like and Not for me |
| `users/{your User UID}/hidden` | What you hid from Continue Watching |
| `users/{your User UID}/settings` | Your settings, one group of them for each TV, and your API keys for Gemini and MDBList |

**On another TV**, or after installing the app again, sign in with the same user, and your settings and keys come back. After that, a setting you change
on one TV goes to the other. The keys only go into the database of the user who signed in on that TV first, and never into your Stremio account.

**If Stremio ever loses something**, choose **Settings › Storage › My own database › Put back into Stremio**. It says how many titles are missing
there before it changes anything.

These stay on each TV: profiles with their Stremio sign-in and PIN, the choices for the Home button and the Search button (Android asks for its
permission again on each TV), and the last source of each title, whose link expires.

## Optional: search with Gemini

1. Open [Google AI Studio's API keys page](https://aistudio.google.com/apikey) and accept the terms.
2. Copy the key it made for you, or choose **Create API key**.
3. On the TV, open **Settings › Add-ons › Gemini in Search** and enter the key with your phone.

The key stays on the TV, and in your own database if you have one. Google gets the words you search for, not what you watch. The free tier has a daily limit, and Google's terms decide what
it may be used for. A search takes one request, and up to three when Gemini is slow or busy. So does each press of More movies or More shows, which
also sends the titles that Gemini found for that search. The TV keeps each answer for a week, so the same search again takes none. At the limit, or
when Gemini doesn't answer, Search says so and shows the closest titles it finds by itself. After a refusal, such as at the limit, it leaves Gemini
alone for a minute up to half an hour.

## Build

Needs Java 21, Gradle 9.4.1 and the Android SDK (platform 36, build-tools 36.0.0), with `sdk.dir` in `local.properties`.

    gradle assembleRelease testDebugUnitTest

If Maven Central refuses downloads, add `-I tools/mirror.gradle.kts`. Signing reads `keystore.properties`, which is never in
this repository: Android only accepts an update signed with the same key. Building your own version? Use your own key, app ID and update address.

A change to the app goes into [CHANGELOG.md](CHANGELOG.md) and [FEATURES.md](FEATURES.md) in the same commit, and every new text into all 8 languages.

## License

[GPL-3.0](LICENSE)
