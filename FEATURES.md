# Everything Couchlight does

Couchlight shows your Stremio account on the TV: your library, your add-ons and where you left off. This is the full list, page by page. What's new
in each version is in the [changelog](CHANGELOG.md).

The pictures were taken with a made-up library.

- [Home](#home)
- [Movies and Shows](#movies-and-shows)
- [A title's page](#a-titles-page)
- [Discover](#discover)
- [My library](#my-library)
- [Search](#search)
- [Sources](#sources)
- [Player](#player)
- [Your marks](#your-marks)
- [Profiles](#profiles)
- [Add-ons](#add-ons)
- [The TV itself](#the-tv-itself)
- [Your own database](#your-own-database)
- [Settings](#settings)
- [Pictures and speed](#pictures-and-speed)

## Home

### Continue Watching

![Continue Watching on Home](docs/screenshots/home.jpg)

- The picture of the title in use fills the screen, over small posters. The title itself is a ticket in the color of its poster.
- The ticket says where you stopped and how much is left, over the episode's own picture or another picture of the film.
- OK plays at once, from where you stopped, with the source from last time.
- The line at the top left changes each time.
- The line of facts says when it ends if you start now.
- The Home button brings you back to the first title. Back never leaves the app.

### New episodes

![A new season in Continue Watching](docs/screenshots/new-episodes.jpg)

- A show in your library comes back by itself when it has a new season or new episodes, behind the title you watched last.
- The three newest are up front. The others stand further along, by the day they came out.
- An episode that isn't out yet has its date and can't be played before it.

### New movies in good quality

![A movie that has a good source now](docs/screenshots/new-movie.jpg)

- New movies often have only recordings from a cinema at first. Add one to your library, and it comes into Continue Watching once there's a good source, with **Now in 4K** or **Now in HD**.
- A good source is 10 GB or more, isn't named as a cinema recording and plays on your TV, and counts only once the movie can be had digitally (TMDB says when, or else 75 days after the cinema).
- Only movies that you haven't started are looked for, in the three months after they can be had digitally: once a day, one after the other, and never while something plays. Once there's a good source, the app stops looking.
- A movie that has a good source when you add it doesn't come up, for it's ready anyway.

### Hold OK for more

![The menu of a title in Continue Watching](docs/screenshots/hold-ok.jpg)

- Go to the title's page, choose a source, or mark the episode as watched.
- Remove a title from Continue Watching, or hide a show until its next season. **Settings › Profile › Hidden from Continue Watching** puts it back.
- What you hide is saved in your Stremio account, so another TV hides it too.

### Rows

![A row that fills the screen](docs/screenshots/row.jpg)

- Every row has the whole screen: one title large, with its poster and story, and the next two beside it as tall slices.
- A slice is cut from a poster without words, where a face is.
- The poster of the title before comes out from behind the open one's.
- A row ends at its last title, which takes the place of the slices.
- Up and Down go from row to row.
- Catalogs named Popular and Trending are one row that takes a title from each in turn and shows it once.
- If an add-on has a list called "For you", it gets rows on Home.
- Hold OK on a title to hide its row. **Settings › Profile › Hidden rows** puts it back.
- Rows refresh by themselves every 15 minutes.

### Your apps

![The apps beside the clock](docs/screenshots/apps.jpg)

- The apps you installed on the TV are circles beside the clock, one Up from Continue Watching, five at a time.
- After them come the TV's own home screen, the Play Store, the TV's settings and quick settings.
- Hold OK on an app to move it or to see its info.

### The menu

![The menu on the left](docs/screenshots/menu.jpg)

- Slim icons on the left open into names when you go there. Only OK opens a page.
- The menu has Search, Discover, My library, Home, Movies and Shows, and your profile with Settings at the bottom.
- **Live** and **Anime** come in when an add-on has channels, sport or anime.
- **Settings › Profile › Tabs** hides pages and changes their order. **Default tab** is the one the app opens with.

### The classic Home

![The classic Home](docs/screenshots/home-classic.jpg)

- **Settings › Profile › Home view › Classic** shows rows of posters instead, with your apps as a row of their own.
- Continue Watching has wide pictures there, or posters.

## Movies and Shows

![The page with shows](docs/screenshots/shows.jpg)

- All catalogs of your add-ons, one row each, six large posters across.
- The facts and the story of the title in use are above the row.
- A page keeps your place in every row.
- A number on a show's poster says how many new episodes it has. **Settings › Profile › New episode badges** changes what it counts.

## A title's page

![A film's page](docs/screenshots/title-film.jpg)

- The logo and the buttons stand over stills of the film that glide by and melt into each other.
- One line says it all: certificate, year, seasons, length, genres and rating. It's in the same order on every page.
- Play and Resume say when the title ends, and for a show which episode they open.
- The other buttons are the source, the watched mark, My library, the trailer, Like and Not for me. Once you're half through, Start over takes the place of the trailer.
- The buttons have the color of the picture. The one in use shows its name.
- The time is always in 24-hour style.

![A show's page](docs/screenshots/title-show.jpg)

### Story and cast

![The story and the cast](docs/screenshots/story.jpg)

One press Up: the whole story, the rating, what the title has won, who directed it, and the faces of the cast.

### A person's work, year by year

![A person's films by year](docs/screenshots/person.jpg)

OK on a face shows what they played in or directed. Every year is a picture from top to bottom. Talk shows and appearances as themselves are left out.

### Episodes

![A show's episodes](docs/screenshots/episodes.jpg)

- One press Down: seasons lie under each other, and the open one is a row of cards in the colors of their pictures.
- The card in use opens wide, with the story, the date and how much is left.
- Up and Down go through the seasons, Left and Right through the episodes.
- Watched episodes have a check mark, and each season says how many are watched.
- **Settings › Profile › Blur episode thumbnails** hides pictures of episodes you haven't seen.

![The menu of an episode](docs/screenshots/episode-menu.jpg)

Hold OK on an episode to choose its source, or to mark it, all episodes before it or its whole season as watched.

### More like this

![Titles like the open one](docs/screenshots/more-like-this.jpg)

A row of large posters. The one in use opens wide, with its logo, facts and story.

## Discover

![The wall of pictures](docs/screenshots/discover.jpg)

A wall of wide pictures with the titles' logos. The one in use is larger and shows its facts and story, and the others make room.
Right at the end of a row goes on with the next one, and Left at its start goes back to the one before. Back leads from anywhere to the sentence above.

![The sentence that filters](docs/screenshots/discover-sentence.jpg)

- The line above the wall is a sentence, and the sentence is the filter: "Popular movies of any genre".
- Up makes it large, OK opens a word, and Up and Down turn it through its choices. The wall changes while you do.
- It filters movies, shows and anime by genre, decade, streaming service in your country, and language, and sorts by popular, best rated or newest.
- **My kind of thing** is there when an add-on has a personal list.

## My library

![My library](docs/screenshots/library.jpg)

- New episodes come first, then what's going on, what you haven't started, and what you've watched, in ever smaller posters.
- The line at the foot says where you are in the title.
- A sentence of its own filters by movies or shows, genre and year, and changes the order.
- A library with many hundreds of titles opens at once.
- What you watch goes in by itself: a film once it's watched, a show from its first watched episode.

## Search

### Speak

![Search listens](docs/screenshots/search-speak.jpg)

Press OK, and talk when it says **Listening…**: it does once the microphone is on, without a tone on Android 13 and later. It listens on the page itself, or in Google's own window if the TV doesn't allow that. The page greets you with other words and ideas each time.

### Type

![Search fills in the title](docs/screenshots/search-type.jpg)

- The title fills in while you type, from the first letter.
- The keyboard lights the letters that come next, and it goes round at its edges.
- Your recent searches are there again. Hold OK on one to remove it.

### Results

![The results of a description](docs/screenshots/search-results.jpg)

- A row of movies and a row of shows, from all add-ons that offer search, each title once. No add-on in particular is needed.
- You can search by name, by genre, by "a movie like …", or for anime.
- With your own Gemini key, you can describe what you want. A colored spark beside your words shows that Gemini found the titles, a magnifying glass that the normal search did.
- The tile at the end of a row asks Gemini for up to 20 more.
- When Gemini has reached its limit or doesn't answer, Search goes on without it.
- Back opens the menu and leaves the results as they are.

## Sources

![The list of sources](docs/screenshots/sources.jpg)

- Play takes the best source that suits this TV and your language. Resume takes the one from last time.
- Sorted by size, Play waits until every add-on has answered, 5 seconds at most, and then takes the largest file.
- The list shows the quality, the kind of release, the sound, the size and the average bitrate, and which source is playing.
- The largest file comes first, within your limit of up to 60 GB, or the best match for the TV.
- You choose between best picture, balanced, fast start and any release, and set the highest quality, HDR or Dolby Vision, surround sound and dubbed releases.
- A debrid service's short "downloading" clip is skipped, and the next file plays.
- Torrents from an add-on play in the app, without a debrid service.
- If a source fails, the app names the add-on that failed and says what to try next.

## Player

![The player](docs/screenshots/player.jpg)

- The title breathes on the screen while the video loads.
- Play is alone in the middle. On the right are audio and subtitles, episodes and sources, with what you use most first.
- On the left is the title's logo, never wider than Like and Not for me next to it. They say what they're for: this show or this movie.
- Only the button you're on is light.
- An episode's name and number are at the top left, the clock and the end time at the top right.
- Labels above the timeline say the year, the resolution, and the video and audio format.
- Intros and recaps skip by themselves, with Undo for 3 seconds. In a season's first episode there's a button instead. **Settings › Streams › Skip intros** changes that.
- Chapters with a name, like an intro or the credits, are marked on the timeline. Up from it leads to them: the chosen one is in the middle, with the names of the one before and the one after.
  Left and Right only choose, while the video plays on. OK goes there, and Down leaves everything as it is.
- After a jump, **Back to 3:54** is right beside the chapter you're in, for five minutes.
- When no chapter marks the end, **Next episode** is the last one, also in a video without chapters. When there is one for the credits, going there brings
  up the offer below.
- The list of episodes has a check mark on those you've watched, and a play sign at the one that's playing.
- You can change the source and stay at the same point.
- Nothing syncs while a video plays. Your progress is kept on the TV every minute, and goes to Stremio and your own database once you pause or leave.
- Playback pauses when the TV goes off or you go to another app, and waits for you.
- The next episode is offered with its picture at the bottom right when the credits start, if their time is known, or else 20 to 45 seconds before the
  end. OK plays it at once. Without a press, **Next episode** fills up in a color of that picture, and then it starts by itself: after 3 seconds if the credits' time is known,
  and otherwise when this one is over. That goes on whichever button you're on, and stands still while you pause or have a list open.
- **Hide** takes the window away, so you can see the credits. The next episode still starts when they're over.
- The next episode is made ready while you watch: its sources are found a minute in, and shortly before the end the app tries the link and gets the
  subtitles. That waits whenever your episode needs the connection. If it isn't done in time, the next episode starts with a search, as before.
- With the controls up, that offer and **Skip intro** are buttons above the timeline: Up leads to them, and OK stays with the button you're on.
- Back closes the controls or an open list. Otherwise it leaves the player.
- After three episodes without a press on the remote, it asks whether you're still watching.
- Where you stopped is saved in Stremio. Without a connection it's kept on the TV and sent later.
- Another video app can play instead. **Settings › Streams › Video player** has the choice.

![The chapters, with the names of the ones before and after](docs/screenshots/chapters.jpg)

![The next episode, offered above the controls](docs/screenshots/next-episode.jpg)

### Audio & subtitles

![The window for audio and subtitles](docs/screenshots/audio-subtitles.jpg)

- Subtitles from the file and from your add-ons, with your languages first.
- Text subtitles always have your own style, not the file's: size, position, color and background, the same for every film. Picture subtitles are scaled to match.
- They move to the top while the controls show.
- **Sync & Style** moves subtitles in time, changes their style, and fits, zooms or stretches the picture.
- **Clear dialogue** lifts voices above music and effects.
- The sleep timer stops after this episode or after an hour.
- Dolby, DTS and TrueHD go to your audio equipment as they are, or are decoded on the TV.

## Your marks

- **Like** counts in Stremio too, and a heart from Stremio counts as a like.
- **Not for me** takes a title out of your library and out of Continue Watching, and keeps it out. Undo brings it back where it stopped.
- **Watched** marks a film, one episode, a season or a whole show, and takes it back.
- A title you've watched has a check mark on every page: a film once, a show with every episode that's out.
- All of it is saved in your Stremio account, so it's there on every TV.

## Profiles

![The settings of a profile](docs/screenshots/settings-profile.jpg)

- Everyone at home has a profile with their own Stremio account, color and, if they want, PIN.
- A profile has its own pages, languages, release types, hidden rows and view of Home.
- A profile can share its streaming add-ons with the others on this TV.
- You sign in with your phone: scan the code, and type there instead of with the remote.

## Add-ons

- Your add-ons come from your Stremio account, in its order.
- **Settings › Add-ons** adds one by its address, moves and removes them. The change goes to all your devices.
- When one add-on fails, the others go on.

## The TV itself

![The buttons on the remote](docs/screenshots/settings-remote.jpg)

- The TV's Home button can open Couchlight. Hold it for quick settings.
- A button of your choice can open Search from any app with the microphone on. **Settings › Remote buttons** can leave that to a second press. Google TV keeps some buttons for itself, such as the one for Gemini on many remotes.
- Google TV's Watch Next row shows what you're watching.
- The app updates itself, and checks each update before it installs.

## Your own database

![The page with your own database](docs/screenshots/settings-storage.jpg)

- A second copy of your library, likes, dislikes and hidden titles, in a Firebase project of your own. The [README](README.md#optional-your-own-database-firebase) says how to set it up.
- Your settings and API keys are there too, and which new movies wait for a good source. Sign in on another TV, or after installing the app again, and they come back.
- Changes go both ways: a setting you change on one TV is there on the other.
- **Put back into Stremio** returns what your Stremio account has lost.
- All of it is stored under the user you sign in with. With the rules from the README, only that user can read it.
- It's off until you sign in, and the app has no database of its own.

## Settings

![The settings for streams](docs/screenshots/settings-streams.jpg)

| Page | What's there |
| --- | --- |
| **Streams** | Source choice, Play or a list, the list's look and order, skip intros, video player, highest quality, largest file, release type, surround sound |
| **Picture & Sound** | HDR and Dolby Vision, frame rate, the TV's resolution, audio output, clear dialogue, audio languages, dubbed releases, text and poster size |
| **Subtitles** | When they start, language, size, position, color, background |
| **Add-ons** | Your add-ons, sharing them with other profiles, Gemini in Search |
| **Profile** | Profiles and PINs, hidden titles and rows, pages, view of Home, new episode badges, blurred pictures, ratings from IMDb or Letterboxd |
| **Language** | English, Spanish, Portuguese, French, German, Italian, Hindi and Arabic |
| **Remote buttons** | The Home button and a button for Search |
| **Storage** | Your own database, reset the cache, clear the TV's storage |
| **About** | Version, updates, what's new |

![The settings for subtitles](docs/screenshots/settings-subtitles.jpg)

## Pictures and speed

- Every page opens with the picture you were just looking at, from memory. Nothing starts black.
- A background that's too blurry for a TV makes way for a sharper picture of the same title, if there is one.
- When the wide picture shows the same as the poster, another one takes its place.
- Every page has one small entrance. What loads later glides in, and nothing jumps.
- The colors of a page come from its picture, and text always stands on a dark part of it.
- Titles, stories and posters follow the language of the app.
