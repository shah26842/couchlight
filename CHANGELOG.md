# Changelog

Write each entry the way you would advertise it to a viewer on the sofa:

- Lead with what the viewer gets, in their words. Say "Torrentio without Real-Debrid", not "P2P sources".
- Start each entry with a short **bold** headline, then one or two short sentences. Keep spotlight descriptions under 25 words before any settings path.
- Use the names that Alder shows on the screen, in **bold**. Say where to find a setting.
- Put each entry under one heading: `### New`, `### Easier to use` or `### Fixes`, in that order, most important first.
- Group small fixes by where the viewer sees them: "Small fixes for Google TV: …".
- Mark at most five entries to show them first in **What's new**. Use `<!-- Spotlight -->` for a text highlight or
  `<!-- Spotlight: whats-new/name.webp -->` for a full 1920×1080 TV screenshot saved as WebP in
  `app/src/main/assets/whats-new/`. Add `<!-- Detail: whats-new/name.webp -->` for a smaller illustration or crop.
  Use `<!-- Player: VLC whats-new/icon.webp -->` to show an example app for external playback.
  Put a bold settings path at the end of the entry to show it on its own line. Remove old pictures after a release.

Put changes that are not released under `## Unreleased`. Before each release, read all of `## Unreleased` again and rewrite
each entry that does not follow these rules. Then rename that heading to the version number.

## 2.74

### Fixes

- **No more "there" for a fake.** A new movie's source is only trusted once the movie can be had digitally, and it has to be 10 GB or more. **Continue Watching** then tells you.
- **New movies are waited for properly.** A slow add-on no longer keeps a movie off the waiting list.

## 2.73

### Easier to use

- **The biggest file really plays.** With your sources sorted by size, Play now waits for slow add-ons too, 5 seconds at most, and then starts the largest file. **Settings › Streams › Sort sources**
- **No messages you can't do anything about.** When Stremio can't be reached, your progress is still kept on the TV and synced later, without a word over your video or your library.
- **Nothing syncs while you watch.** What you've watched is kept on the TV, and goes to Stremio when you pause or leave the video. The connection is all for the picture.
- **Wide logos keep to their place.** In the player, a title's logo is never wider than the two thumbs beside it.

## 2.72

### Easier to use

- **The next episode starts sooner.** While you watch, the app finds the next episode and gets it ready. It waits whenever your episode needs the connection.
- **Less waiting at the credits.** When the credits' time is known, **Next episode** now starts by itself after 3 seconds instead of 7.
- **A calmer title page.** The picture behind a title moves more slowly.

## 2.71

### New

- **Know when a new movie is worth watching.** Add a movie that only has cinema recordings to your library. Once a good source is there, it stands in **Continue Watching** with **Now in 4K** or **Now in HD**.
- **One press, and talk.** Your button for Search now opens it with the microphone on. **Settings › Remote buttons › The button starts the microphone**

### Easier to use

- **Know when to talk.** Press OK in **Search** and it says **One moment…** at once. **Listening…** and the waves come when the microphone is really on, so your first words aren't lost.
- **No more tone before you talk.** On Android 13 and later, Search listens without a sound.
- **Back leads to the filters.** In **Discover**, press Back anywhere on the wall to change what it shows. Down brings you back to the same picture, and Back again opens the menu.
- **Nothing resets the next episode.** **Next episode** keeps filling up, whichever button you're on and also with the controls up.
- **Hide only hides.** Press **Hide** to see the credits. The next episode still starts when they're over.
- **A little more picture.** The title's logo and an episode's name are smaller in the player.

### Fixes

- **No rating, no "NA".** A title without an IMDb rating shows nothing in its place.

## 2.70

### Fixes

- **Two hours is "2h" again.** A length of whole hours has no "00m" after it, and its **Ends** time next to **Play** stays.

## 2.69

### Easier to use

- **The next episode starts by itself.** **Next episode** fills up in a color of its picture, and then it starts: 7 seconds into the credits if their time is known, and otherwise when this one is over. Press **Hide** to stay. The time waits while the controls are up.

### Fixes

- **When it ends, for every length.** A movie of exactly two hours had no **Ends** time next to **Play** with some add-ons.

## 2.68

### Easier to use

- **The next episode gets out of the way.** Its window goes after 5 seconds, while **Hide** fills up, and it's back whenever you bring up the controls. Press **Hide**, and nothing starts by itself.
- **See which episodes you've watched.** They have their check mark in the player's list too, and the one that's playing has a play sign.
- **Discover reads like a page.** At the end of a row, Right goes on with the next one, and Left goes back to the row before. Left opens the menu only from the very first picture.
- **See more around it.** The picture you're on in **Discover** is a little smaller, and so is an episode's name in the player.
- **A logo as high as its buttons.** In the player, the title's logo and the thumbs next to it are in one line.

## 2.67

### Easier to use

- **See where a chapter leads.** Press Up from the timeline, and the chapters before and after have their names there. Left and Right only choose, and the video plays on until you press OK.
- **Back to where you were.** After a jump, the chapters have **Back to 3:54** right beside the one you're in.
- **Only chapters with a name.** "Chapter 7" doesn't say where it leads, so chapters like that are gone from the timeline.
- **The next episode is the last chapter.** It's there when no chapter marks the end. Its button is gone, for a calmer row.
- **A smaller logo.** The logo next to the thumbs takes a little less room.
- **Back closes the controls in one step,** also from the chapters.

## 2.66

### Easier to use

- **A calmer player.** Play stands alone in the middle. The logo is on the left, and the other buttons are on the right, with the ones you use most first.
- **Like the show, not the episode.** The thumbs are next to the logo now and say what they're for: **Like this show** or **Like this movie**.
- **Hide the next episode.** The window near the end is smaller and has a **Hide** button. Press it, and nothing starts by itself. **Next episode** is always among the buttons.
- **The name out of the way.** An episode's name is at the top left, across from the clock. The year is with the labels above the timeline, for movies and shows alike.
- **Back always leaves.** Back takes you out of the player, also while **Skip intro** or the next episode is offered. Only the controls or an open list close first.
- **A shorter Undo.** After an intro was skipped, **Undo** shows for 3 seconds instead of 7.

### Fixes

- **Small fixes in the player:** a chapter's name no longer flashes when the controls come up, and an OK pressed just as an intro is skipped no longer brings it back.

## 2.65

### Easier to use

- **See what's next.** The offer near the end of an episode shows a picture of the next one.
- **Skip intro and the next episode join the controls.** Bring up the controls, and both are buttons above the timeline. Press Up to get there. OK still pauses.
- **See which button you're on.** In the player, only the chosen button is light now. Play used to stay white all the time.

### Fixes

- **The next episode is offered again.** Near the end of some episodes the offer never came. Now it does, and a little earlier: when the credits start, or else 20 to 45 seconds before the end.

## 2.64

### New

- **Your settings come along.** With your own database on, your settings and API keys are saved there too. Sign in on another TV, and everything is as you left it. **Settings › Storage › My own database**.
- **Put back into Stremio.** If your Stremio library ever loses titles or marks, get them back from your own database. **Settings › Storage › My own database**.

### Easier to use

- **Sharper backgrounds.** A picture that's too blurry for a big TV makes way for a sharper one of the same title, if there is one.

## 2.63

### New

- **New episodes on Home.** When a show you follow has a new season or new episodes, it's back in **Continue Watching**, right behind the title you watched last. The three newest are up front. To put one off, hold OK and choose **Hide until the next season**.

### Easier to use

- **Popular and trending.** What's trending was hidden far behind the popular titles. Now the two take turns in one row, each title once.
- **Not for me means gone.** A movie or show you mark **Not for me** leaves **Continue Watching** too. Undo it, and you go on where you stopped.
- **Hidden titles come along.** What you hide from **Continue Watching** is saved in your account now. A new TV hides it too, and **Settings › Profile › Hidden from Continue Watching** can still put it back.

### Fixes

- **Steady colors on Home.** The open card keeps the color of its poster when the row around it changes.

## 2.62

### Easier to use

- **Anime in your search results.** When an add-on has its own search for anime, **Search** now asks it too. The titles stand in the rows **Movies** and **Shows**, each one once.

## 2.61

### Easier to use

- **Search works with any add-on.** The names you see while typing now come from every add-on that offers search, so **Search** keeps working when you remove Cinemeta.
- **Titles from the first letter.** The best-known movies and shows appear at once while you type, even before your add-ons answer.

### Fixes

- **A movie like Fargo means the movie.** When several titles share a name, **Search** goes by the kind you ask for and the one that everybody knows.
- **"Fast & Furious" can be typed with its "&".** **Search** no longer loses the title at that sign.
- **A funny movie is a comedy.** Without Gemini, descriptions with the word "movie" no longer lead to TV movies.

## 2.60

### Easier to use

- **See what's around it.** The picture you're on in **Discover** and **My library** is only a little larger than the others again, so it no longer hides them, and they stay bright. In **My library** a thin light frame shows where you are.

## 2.59

### Easier to use

- **New episodes come first.** **My library** now opens with the shows that have something new for you, in its largest posters.
- **See where you are.** In **My library** the poster you're on grows to full size, and the others step back. In **Discover** the open picture is larger too.
- **A big library opens right away.** The TV remembers where you are with each title, so **My library** no longer works it all out again each time. **Discover** moves more lightly as well.
- Mark a title as watched or remove it in **My library**, and you stay where you were, on the next one.

### Fixes

- **Mark as watched** in **My library** marks all episodes of a show that are out, as it does on the other pages. Before, a show with new episodes stayed where it was.

## 2.58

### New

- **Discover is a wall of pictures.** Wide pictures from edge to edge, each with its title's logo. The one you're on opens larger and says what it is: year, seasons, length, genres, rating and story.
- **Say what you're looking for.** The line above the wall is a sentence, like **Popular comedy shows from this year**. Press Up, choose a word, press OK and turn it: the wall changes with it. Your sentence is kept for the next time.
- **My library, from now to then.** Large posters for what's going on, smaller ones for **New episodes** and **Not started yet**, and the smallest for **Watched**. The line at the bottom says where you are in the title. The same kind of sentence narrows it by genre and year, or sorts it by name.

### Easier to use

- **My kind of thing** is the new name in Discover for the personal list of an add-on.
- Back in an open word brings back the titles you had before.
- Hold OK no longer offers to mark a title as watched when it already has its check mark.

### Fixes

- The app no longer closes by itself on Android 6 when a page shows check marks.

## 2.57

### New

- **Every tab makes an entrance.** Home, Movies, Shows, Discover, My library and Search now come in with the same small motion: the titles rise into their place as they fade in. The first title and its picture come in with the page instead of half a second later.

### Easier to use

- **A calmer info page.** The logo now comes up in its own place instead of flying in from the page before.
- **Ratings come in softly.** When a rating arrives a little later on the info page, the line glides aside for it instead of jumping.
- **The same facts on every page.** Year, seasons, length, genres and rating now stand in the order of the info page everywhere, and a show always says how long an episode is. Where there's less room, there are fewer genres.

### Fixes

- The last page's title and greeting no longer show for a moment when you open another tab.
- Posters no longer blink when a row is refreshed right after its page opened.

## 2.56

### New

- **Watched titles have a check mark everywhere.** On Home, Movies, Shows, Discover, My library, in Search, under More like this and on a person's page. A show gets it once you've seen every episode that's out.
- **The info page makes an entrance.** The logo glides from where you just saw it to its place, and the buttons spread out from behind **Play**.

### Easier to use

- **More like this opens with its pictures.** The way there shows once the first titles are loaded, and the page takes the colours of the title you're on from the start.
- **Pictures stand still a little longer.** On Home and on the info page, the picture behind now waits two seconds before it slowly begins to move.

## 2.55

### Easier to use

- **Rows on Home move as one.** In the rows of movies and shows, the next picture opens from its tile and slides in with the others. Back to the left, it closes again.
- **Pictures stand still first.** On Home and on the info page, the picture behind waits a moment before it slowly begins to move.

### Fixes

- **A steady Play button.** On the info page, **Play** and **Resume** have their full shape and colour from the start.

## 2.54

### Easier to use

- **Titles open at once from every page.** From **Movies**, **Shows** and the other pages with posters too, the info page starts with the picture and the logo you were just looking at.
- **One picture for the whole title.** **Story and cast** and **Episodes** open over the picture of the info page, out of focus. Nothing has to load first, and the story is easier to read.
- **Speak has its posters right away.** The wall of posters behind it comes from the TV's memory.
- **Posters load faster.** Small ones are fetched in a small size, not in the largest.

## 2.53

### Easier to use

- **Titles open with their picture.** The info page starts with the picture you were just looking at, not with a black screen. So do the player and the list of sources.
- **Pages are there sooner.** A picture that's already on the TV in another size shows until the sharp one is in. A person's movies and shows are fetched while you rest on their face.
- **Faster tiles on Home.** The first ones of a row are there sooner.

### Fixes

- **Posters no longer flash.** On Home, the next poster slides in over the one before, which moves back behind it.

## 2.52

### Easier to use

- **Two different pictures of each title.** In Home's rows, the big picture no longer repeats the poster beside it, if the title has another one.
- **See what came before.** The poster of the title before peeks out behind the one you're on. The next two titles are a bit wider.
- **Reset cache.** Fetches all pictures again, as on a new TV. Profiles, add-ons and settings stay. **Settings › Storage**

### Fixes

- **Player buttons in one line.** Play is now level with the buttons beside it.

## 2.51

### Easier to use

- **More of each title on Home.** The rows below Continue Watching show the poster of the title you're on and three lines of its story. The next two titles are wider.
- **The end of a row looks like one.** At the last title, the posters before it peek out at the left.
- **Faster pictures on Home.** The tall pictures come in about twice as fast the first time, and many are ready before you get there.
- **Episodes, right beside Play.** In the player, **Episodes** takes the place of **Start over**. Movies have just Play in the middle.

## 2.50

### New

- **Watched titles in Search.** Movies you've seen, and shows you've finished, have a check mark in the corner.

### Easier to use

- **Home goes up and down.** Press Down, and the next row comes up from below with its whole page. Up brings the last one back.

## 2.49

### Easier to use

- **24 hours, everywhere.** Every clock and every end time now reads like 21:30, also when your TV itself uses AM and PM.

## 2.48

### New

- **More like this, for shows.** On a show's page, go up past **Story and cast** to find shows like it.

### Easier to use

- **When does it end?** On a title's page, **Play** and **Resume** say what time you'll be done. For a show they also name the season and the episode.
- **How long is an episode?** A show's page has it after the number of seasons.
- **A star and a number.** On a title's page, on people's pages and in **Search**, that's all a rating is now, with dots between the facts.
- **Like comes first.** In the player, **Like** is now left of **Not for me**, as it is on a title's page.

### Fixes

- **Story and cast** shows long names whole.

## 2.47

### Easier to use

- **More room for the title you're on.** On **Home**, two next titles stand beside it instead of three, and the tall picture of the title before is as wide as they are. It has less color and no words, so you can see it's behind you. The names of the rows stay in place while you move along.
- **More picture on the ticket.** In Continue Watching, the color over the picture is a little thinner.

## 2.46

### Easier to use

- **The one before.** On **Home**, a row now also shows the title before the one you're on, as a tall picture at the left.
- **Every rating, everywhere.** All the tall pictures on **Home** have their rating, beside a star. On the title you're on, its tag is the quieter one that Movies and Shows have.
- **Two pictures of a film.** In Continue Watching, a film's ticket has a picture of its own, not the one that fills the screen.

## 2.45

### Easier to use

- **A ticket in color.** In Continue Watching, the title you're on has the color of its poster, with the picture of the episode you're in, or of the film, behind the words.
- **Thumbs on the right.** **Like** and **Not for me** are right of **Play** again on a title's page, and now also in the player. The sources and **Mark as watched** are on the left, and in the player the sources, **Episodes** and **Audio & subtitles**.
- **The rating at a glance.** **Home** shows it beside IMDb's yellow badge.
- **How long is the next episode?** The ticket says so, beside **Next episode**.
- **You can see that you're in your apps.** The rest of **Home** gets darker, and the open app has the color of its logo. Five circles show at once, and **Quick settings** is the last one.

### Fixes

- Small fixes: posters in Continue Watching keep their picture while you move along the row, and **More like this** has more room between the heading and the posters.

## 2.44

### New

- **A new Home.** What you're watching fills the whole screen, and a **Resume** ticket shows where you stopped. The line at the top left says something else each time.
- **Every row has a page of its own.** Press Down: one title fills the screen, and the next ones stand beside it as tall slices. OK opens its page. The slices run out at the end of the row, so you know you've reached it.
- **Your apps beside the clock.** Press Up from Continue Watching to open one. Hold OK to move it.
- **The old Home is still there.** Choose **Classic** to get it back. **Settings › Profile › Home view.**

### Easier to use

- **The buttons on a title's page changed sides.** The trailer or **Start over**, **Mark as watched** and the sources are now right of **Play**. **Add to my library**, **Like** and **Not for me** are left of it.
- **More like what?** The page below a movie now has its name at the top: **More like Dune**.
- **The open season stands out.** In a show's episodes, the closed seasons above and below it have softer colors.
- **Posters first in Search.** Titles without a poster now come after the ones that have one. If only one title has exactly the name you typed, it keeps its place.
- **One title, one tall picture.** On a person's page, a year with only one title shows a picture made for that shape.
- **Skip intros says what it does.** **By itself** is the default: it skips the intro and recap, and shows a button in the first episode of a season. That now also works with add-ons that don't start each season at episode 1. **Settings › Streams › Skip intros.**

## 2.43

### Easier to use

- **More like this is only about what's next.** The logo of the title you came from is gone, and the posters sit in the middle of the screen.
- **Smaller signs.** On a title's page, the names above and below the picture are smaller, with a plain arrow beside them.

### Fixes

- Small fixes: in **Story and cast**, the title is no longer close to the top edge. It's now in line with the clock, which stays in the same place on more pages.

## 2.42

### Easier to use

- **A calm walk through the years.** On a person's page, the big picture stays in its place and melts into the next one. Only the years beside it take a step, and each of them shows its number.
- **The picture comes first.** On a title's page, the names above and below the picture are softer, so they no longer draw your eyes away from it.
- **A name in its own color.** **Story and cast** starts with the title in words, in the color of its logo.

### Fixes

- Small fixes: **More like this** has no black bar at the top, the picture on **Home** has no thin line across it, and Up and Down on a person's page no longer slide the whole page sideways.

## 2.41

### New

- **A title's page that moves.** Scenes from the movie or show glide by behind its name. The buttons are in one row, and the one you're on says what it does. **Resume** shows the episode and how much is left.
- **Story and cast, one press up.** The whole story, the rating, the awards and the faces of the cast have a page of their own. Up opens it, and Down opens the episodes or **More like this**. The lines at the right edge show where you are.
- **A person's movies, year by year.** In **Story and cast**, press OK on a face. Every year is a picture from the top of the screen to the bottom. Left and Right change the year, Up and Down the title.
- **A new look for More like this.** The posters are big, and the one you're on opens wide with its logo and story.

### Easier to use

- **Know which episode is next.** **Play** names the season and episode that it opens, also before you start it.
- **See who found it.** In **Search**, a colored spark beside your words means that the titles come from Gemini. A magnifying glass means the normal search.
- **Start over is where you need it.** Halfway through a movie or an episode, the button beside **Resume** starts it again. Before that, it plays the trailer.

### Fixes

- Small fixes for shows: a black logo turns white, so you can read it, the logo and the clock above the episodes are on one line, only the open episode says **Watched** in words, and **Play** skips episodes that you marked as watched in another app.

## 2.40

### New

- **Episodes in color.** A show's seasons lie under each other. The open one is a row of big cards, each in the color of its own picture. Up and Down change the season, Left and Right the episode.
- **A button for Search.** Give one button on your remote to **Search**, and it opens from any app. Press it again to talk. **Settings › Remote buttons › A button for Search**

### Easier to use

- **See what you've watched.** Watched episodes have a check mark on their picture, and each season says how many you've seen.
- **Mark a whole season.** Hold OK on any of its episodes.
- **Back keeps your results.** In **Search**, Back opens the menu beside the titles it found, instead of leaving them.
- **The keyboard holds on to you.** Down from the bottom row goes to the top row. The **Speak** key made room for a wider **Space**.

### Fixes

- **More room beside the menu.** Rows no longer touch the profile's circle.

## 2.39

### New

- **More where that came from.** At the end of what Gemini found, **More movies** or **More shows** brings up to 20 other titles that fit.

### Easier to use

- **You can see when it's searching.** The lights in **Search** wave while you talk. Then one light runs along them while it looks.
- **Home starts the apps over.** The Home button takes you to the first title in **Continue Watching**, and **Apps** begins at the first app again.

### Fixes

- **"Press OK and talk" is on one line.** It's now above the row of lights in **Search**, larger and in line with the question.
- **The rating stays in one piece.** On a show's page with a lot to say, "9.0" broke in two.

## 2.38

### Easier to use

- **More titles for what you describe.** Gemini brings up to 20 movies and 20 shows, instead of 12 titles in all.
- **Search waits for OK.** Open it, press OK and talk. The microphone stays off until then.
- **The menu waits for OK.** Moving over a name no longer opens that page. OK opens it and closes the menu.
- **The keyboard goes round.** In **Search**, Right at the end of a row takes you to its start, and Left to its end.
- **The same search costs nothing.** Your TV remembers what Gemini found for a week, also when you're at the limit.

### Fixes

- **Search listens on its own page again.** After one failed try, OK opened Google's voice window instead.
- **A page you choose from Search closes the menu.** It stayed open, on **Search**. The same goes for coming back from
  **Search** or **Settings**.
- **Gemini answers more often.** When it's slow or busy, **Search** asks again, and shows you the closest titles in the meantime.

## 2.37

### New

- **Say it or type it.** **Search** listens as soon as it opens. Press right for the new keyboard, and Back to go to the microphone again.
- **Titles fill in while you type.** A few letters bring up the movies and shows they could be, and the next letters light up.
- **Movies and shows in rows of their own.** The poster you're on opens into a wide picture with the story.

### Easier to use

- **Another welcome every time.** **Search** greets you with new words and ideas, some about what you watched lately.
- **Search goes on without Gemini.** When it's at its limit or doesn't answer, you see the closest titles instead of an error.

## 2.36

### New

- **What you watch is in My library** Films and shows go into **My library** by themselves once you've watched them. **Not for me** keeps them out.

## 2.35

### Easier to use

- **Names in plain letters.** **My library** and **Discover** write the title's name above the posters, instead of its logo.

### Fixes

- **Back opens the menu in My library and Discover too.** From the buttons at the top it jumped to **Home**.

## 2.34

### Fixes

- **Back opens the menu from your apps too.** It went to **Continue Watching**. Right takes you back to the app you were on.

## 2.33

### Fixes

- **No more apps behind the menu.** Only a strip of the previous app shows beside it, as in the other rows.
- **Close app is gone from the menu.** Android doesn't let one app close another. **App info** still opens the page with **Force stop**.

## 2.32

### Easier to use

- **A calmer background behind your apps.** You only see the app's colour, without a second icon.
- **Your apps scroll like the other rows.** The app you're on stays at the left and the row moves.
- **More room around your apps.**

## 2.31

### Easier to use

- **Put your apps in any order.** Hold OK on an app and choose **Move left** or **Move right**. The menu stays until the app is where you want it.
- **Close an app from Home.** Hold OK on it and choose **Close app**. On newer TVs this opens the app's page in the TV's settings, where you choose **Force stop**.
- **Each app has its own background.** Its icon and its colour fill the screen behind the apps.
- **More room around your apps.** They have the same space around them as **Continue Watching**.

### Fixes

- **No more setup wizard among your apps.**

## 2.30

### New

- **Your apps on Home.** Press Up from **Continue Watching** for the apps you installed, the TV's own home screen, **Add apps**, **Quick settings** and **TV settings**. Hold OK on an app to move it to the front.

### Easier to use

- **Settings at the bottom of the menu.** Your profile took the place of **Apps**, which moved to Home.

### Fixes

- **A paused video stays paused.** Come back from another app and the video waits for you to press Play.

## 2.29

### Easier to use

- **Home brings you back where you were.** Press Home in another app and Couchlight opens on the same screen and title. Press it again to go to the start of **Continue Watching**.
- **See a title leave Continue Watching.** When you remove one, it shrinks away and the next titles slide into its place.
- **Only the title while a video loads.** The name of the source no longer shows under it.

## 2.28

### Fixes

- **Subtitles no longer print over each other.** Lines that belong to the same moment now stand neatly under each other.

## 2.27

### Easier to use

- **Subtitles are one press closer.** In the player, **Audio & subtitles** now comes before **Episodes**.

## 2.26

### New

- **Start over from the player.** A new button beside **Play** takes you back to the beginning.

### Easier to use

- **Tidier buttons in the player.** **Play** is in the middle with **Next episode** beside it, the thumbs are at the left, and the rest is at the right.
- **See at once where you are in Audio & subtitles.** Only the place of the remote is filled in. The open tab has a line under it, and the active choice has a dot.
- **A dot before the video's quality.** The year and the labels for quality and format no longer run together in the player.

### Fixes

- **Audio & subtitles stays in front.** The player's buttons no longer appear behind it after you pick subtitles, and Down no longer leaves the window.
- **The dot follows your choice.** It moves as soon as you pick other subtitles, and the list keeps its order.

## 2.25

### Easier to use

- **Keep your place in Continue Watching.** When you remove a title, the row stays where it is and the next title takes its place. It no longer jumps back to the start.
- **A centred menu.** The pages in the menu are in the middle again, as far from the profile at the top as from **Apps** at the bottom.

## 2.24

### Easier to use

- **See that a row goes on.** A strip of the previous title stays in view at the left, and a strip of the next one at the right. It works in every row, also in **Search** and in similar titles.

## 2.23

### Easier to use

- **Home in the middle of the menu.** **Discover** and **My library** are above it, **Movies** and **Shows** below. To change the order, move any of them, now also Home and **Search**. **Settings › Profile › Tabs**
- **One clock everywhere.** The list of sources, **Settings**, **Add-ons** and the profiles show the same clock in the same place as the other pages.

## 2.22

### Easier to use

- **A softer clock.** The colour around the clock now follows the shape of the digits instead of filling an oval.
- **A shorter line for the next episode.** **Next episode** is gone from the line below a show's logo.
- **The same facts in the same order everywhere.** Info pages, **Discover** and **My library** now show the year, the time, the genre and the seasons, like Home. For a show, the time is that of a usual episode.

## 2.21

### Easier to use

- **The clock is back at the top right.** On Home and info pages, a little of the picture's own colour sits softly around it, so you can read it on any picture. The player shows it in the same place, with the end time below.
- **More genres on info pages.** You see up to three, after the length, in the same order as on the other pages.
- **My library.** That's the new name of **My Couchlight** in the menu, and of its buttons.

## 2.20

### Easier to use

- **More of the picture on info pages.** The colour around the text is no longer solid, so the picture shines through it a little.

## 2.19

### Easier to use

- **A calmer player.** The end time is under the clock, the logo at the top right is gone, and a trailer says **Trailer** once.
- **Pictures that fade evenly.** On Home, **Shows** and **Movies** the picture melts into the colour in one straight line, and descriptions stay on the colour.
- **A menu that stays still.** The clock hides while the menu is open.

## 2.18

### Easier to use

- **Picture subtitles closer to your size.** Blu-ray subtitles in capitals came out larger than text subtitles. They are now measured by their letters alone, without tails and brackets.
- **A tidier clock in the menu.** It's as wide as the profile icon above it. When the menu opens, it lines up with the names.
- **The trailer beside Play.** On info pages, **Trailer** and **Choose a source** traded places.

## 2.17

### Easier to use

- **The clock always on the left.** It's under your profile in the menu, and at the top left in the player and on info pages. The title's logo is at the top right there.

## 2.16

### Easier to use

- **The time, always in the same place.** On **Home**, **Shows** and **Movies**, the length or the time left comes right after the year or the episode.
- **Subtitles the same size in every film.** Your size now counts for the whole screen, whatever the film's shape, and Blu-ray's picture subtitles are matched to it.
- **A clock you can read.** It moved from the top right, over the picture, to the dark corner beside your profile.

## 2.15

### Easier to use

- **A cleaner Continue Watching.** The time left stands in the line under the title at the top. The wide pictures and the posters show only the progress bar.
- **Subtitles that always look the same.** Every text subtitle uses your size, colour and background, whatever style the file asks for. Text comes before the picture subtitles of Blu-ray files, which can't be restyled.
- **Menu icons in one style.** The **Home** and **Movies** icons are outlines like the others, and all icons look equally large.

## 2.14

### Easier to use

- **Only the facts you need while watching.** The player shows the resolution, like **2160p**, and the video and audio format. The other badges are gone.
- **The end time follows your TV's clock.** On a 24-hour TV, the player says **Ends 21:40** instead of 9:40 PM.

## 2.13

### Easier to use

- **Bring your own database.** Couchlight no longer has a Firebase project of its own. Sign in once more with your project's Web API key, email and password. **Settings › Storage › My own database**
- **Discover opens on Movies** when no add-on has a **For you** list.

## 2.12

### New

- **A slim menu on the left.** It replaces the bar at the top. Press **Left** from the first title in a row to open it and see the names, and **Right** to go back to where you were.
- **Choose a source from the title's page.** A new button next to **Play** lists every source. For a show, it's for the episode that **Play** would start.
- **Wide pictures or posters in Continue Watching.** Choose the look you like. **Settings › Profile › Continue Watching cards**
- **See the episode you stopped at.** A series in **Continue Watching** shows a picture of that episode instead of the show.
- **Know how long an episode is.** A show's details at the top now include its usual episode length.
- **Like a title.** Press the thumbs up on a title's page, while it plays, or after holding **OK** on its poster. It also gets a thumbs up in Stremio when Stremio's server answers. A heart from Stremio counts as a like too.
- **Mark an episode or a whole show as watched.** Use the eye on a show's page, or hold **OK**: in **Continue Watching** it marks the episode, on a poster the whole show.

### Easier to use

- **See what each button does.** On a title's page, the button you select shows its name below it.
- **Icons that don't look alike.** **My Couchlight** is now a bookmark. The tick only means watched.
- **Like and Not for me while watching.** They replace **Playback speed** and **Info** in the player.
- **A calmer wait after skipping.** When a video has to load again, a small version of its title breathes on the screen instead of the loading ring.
- **See the picture above the posters.** On **Home**, **Shows** and **Movies**, the picture behind the rows is now smaller, at the top right, and fades into a colour of its own.
- **Cleaner rows on Shows and Movies.** The length or number of seasons is now under the title at the top, as on **Home**, instead of under the posters.
- **Skip intro goes away in time.** The button hides at the earliest end that's known, or after 5 seconds when Couchlight is only guessing.

## 2.11

### New

- **Pictures in the episode list.** The player's **Episodes** list now shows a picture of each episode. If you blur pictures of episodes you haven't seen, they're blurred here too.
- **Bigger posters.** The rows on **Home**, **Shows** and **Movies** now show six large posters across.
- **Wide Continue Watching cards.** Each card shows a wide picture with your progress and the time left, without the name.
- **An episode's year in the player.** It's now next to the season and episode number, as it already was for films.

## 2.10

### New

- **Episodes while you watch.** A new button in the player lists this season's episodes. Pick one to play it.

### Easier to use

- **Home starts at Continue Watching.** The Home button, and OK on **Home** at the top, go to the first title in **Continue Watching**.
- **Subtitles you can read while the controls show.** They move to the top of the picture, clear of the title and buttons, and back when the controls go.
- **A shorter subtitle list.** Timing and color are now only under **Sync & Style**, not in the **Subtitles** list as well.

## 2.9

### Easier to use

- **A calmer start.** While a video loads, you see its title gently breathing instead of the buttons. If it takes longer, a line below says what's happening.
- **Back stays in Couchlight.** On **Home**, Back no longer drops you into the TV's own launcher. From any other page, it takes you to **Home**.
- **Names for an add-on's "For you" lists.** They're called **Movies for you** and **Shows for you** on **Home**, and **For you** in **Discover**.

## 2.8

### New

- **Describe it, and Gemini finds it.** Say "that film where a man relives the same day" in **Search** to get titles you can play. It needs your own free Google AI Studio key. **Settings › Add-ons › Gemini in Search**

### Easier to use

- **Search listens right away.** Open **Search** and say what you want to watch. Press Back to type instead.
- **Turn the TV off, and it pauses.** When the TV is back on, playback waits where you left it until you press Play.

## 2.7

### Easier to use

- **Play starts the largest file.** It stays within your **Largest file** limit and picks one in your language. Prefer the old choice? Set **Settings › Streams › Sort sources** to **Best match**.
- **No more "downloading" clips.** When your debrid service doesn't have a file yet, Couchlight skips it and plays the next largest from all your add-ons.
- **Resume starts right away.** Couchlight remembers the source you used for each film and episode, and plays it without searching again.
- **See each source's bitrate.** The source list shows the average in Mb/s under the size.
- **Straight to Settings.** Select your profile letter to open **Settings** right away. Switch profile is in **Settings › Profile**.
- **Even bigger files.** The size limit now also goes to 55 and 60 GB. **Settings › Streams › Largest file**
- **Continue Watching plays right away.** Press OK to go on where you were. Hold OK for **Info**.
- **Subtitles exactly as you like them.** Set their size and height in percent, like in Stremio. This now also works for Blu-ray's picture subtitles. **Settings › Subtitles**, or while watching.
- **My Couchlight opens faster.** A big library no longer has to be drawn in one go. Discover's list does the same.
- **Intros skip themselves.** When the times are known, a series' intro and recap go by without a press. **Undo** brings it back, and a season's first episode is never skipped by itself. If Couchlight is only guessing, you get a button. **Settings › Streams › Skip intros**
- **Info pages are easier to read.** Behind the text, the picture melts into a dark colour taken from the picture itself.
- **Quick settings opens the TV's own panel.** You'll find it under **Apps**.
- **Know whether your likes are saved.** **Sync now** under **My own database** always fetches your likes and tells you when Stremio doesn't answer.

## 2.6

### Easier to use

- **See which source is playing.** The list under **Change stream** marks it with **Playing** and opens on it.

## 2.5

### New

- **Largest files first.** The list under **Change stream** is now sorted by size. Prefer the old order? Change it in **Settings › Streams › Sort sources**.
- **Bigger files allowed.** The size limit now also goes to 45 and 50 GB. Larger files move to the bottom of the list. **Settings › Streams › Largest file**

## 2.4

### New

- **Your own database, with your own login.** Sign in to keep a second copy of what you watch, love and dislike. Change the password or sign out whenever you want. **Settings › Storage › My own database**

## 2.3

### New

- **All your apps in one place.** The new button beside the clock opens **Apps**, with the Play Store and shortcuts to your TV's settings.
- **Home opens Couchlight.** Make it your TV's home screen, and hold Home for quick settings. Turn it on in **Settings › Home button**.

## 2.2

### New

- **Your own copy of your library.** What you watch and mark is also saved in your own database, if your account has one. See it in **Settings › Storage**.

## 2.1

### New

- **Our own version.** Built from Alder's open source code. Updates come from our own page, and crash reports aren't sent anywhere.
- **Personal lists up front.** If an add-on brings a list called "For you", it comes right after Continue Watching on **Home**, and **Discover** opens on it.
- **Not for me.** Press the thumbs down on a film or show, or hold OK on its poster, and it leaves your lists.
- **Mark films as watched.** Press the eye on a film's page, or hold OK on its poster.
- **Fresh rows without a restart.** Rows check for new titles when you come back, and every 15 minutes while the app is open.

## 2.14

### Easier to use

- **Find titles in any language.** Filter **Discover** by language, next to **Genre**, **Decade**, **Service** and **Sort**.
- **See Alder before you install it.** The new website shows real TV screens and how Alder picks a source for you. The Downloader code is one press away.
### New

- **Better sound on surround systems.** Put releases with 5.1, 7.1 or Atmos audio first, even when another source is sharper. **Settings → Streams → Surround sound → Prefer 5.1 and up**.
### Fixes

- **Keep add-on subtitles when a later request fails.** Subtitle files that already loaded stay in **Audio & subtitles** instead of disappearing.
- **Slow search add-ons now show their results.** Add-ons like AI Search have more time to answer in **Search**, while other add-ons still show results as they arrive.
- **Open titles with TMDB ids.** Titles stored under a TMDB id now open their details page. **My List** and watch progress stay on the same title.
- **Watch Next keeps up when you press Home.** Leave a video with the Home button and your TV's Watch Next row shows your new position.
- **Watch Next cards show the full poster.** The Google TV home row uses the vertical poster art instead of a cropped still.
- **Next episodes look right on Google TV.** A series waiting on its next episode shows no empty progress bar in Continue Watching.
- **Search works when you press Enter.** Press Enter in the Search box to run the search, and Alder no longer crashes there.
- **Play streams without a crash.** Starting or resuming a stream no longer closes Alder.

## 1.4

### New

- **Movies in your language.** Titles, stories, posters and episode names follow Alder's language, not only English. Select **Settings → Language → App language**.
<!-- Spotlight: whats-new/p2p.webp -->
- **Torrentio without Real-Debrid.** Choose a **P2P** source from Torrentio and play it right in Alder, without a debrid account.
<!-- Spotlight: whats-new/discover.webp -->
- **Meet the new Discover tab.** Browse movies, shows and anime in **Discover**. Filter by genre, decade or streaming service in your country.
<!-- Spotlight: whats-new/anime.webp -->
- **Anime has its own tab.** Open **Anime** when your add-ons offer an anime catalog. Pick a series to browse its seasons and episodes.
<!-- Spotlight: whats-new/speed.webp -->
- **Watch at your speed.** Choose 0.75× to 2× in **Playback speed**. Alder remembers your choice for the next episode.
<!-- Spotlight -->
<!-- Player: VLC whats-new/external-icon.webp -->
- **Use an external player.** Choose a video app installed on this TV. Alder passes it the stream, playback position and selected subtitle. **Settings → Streams → Video player**.
<!-- Detail: whats-new/sources.webp -->
- **Find more sources.** Alder checks more add-ons for each title. Slower debrid add-ons have up to 45 seconds to answer.
- **Fill more of your TV screen.** Choose **Zoom** or **Stretch** to make black bars smaller. **Audio & subtitles → Sync & Style → Picture**.
- **Read comfortably from the sofa.** Make text, posters and buttons larger across Alder. **Settings → Picture & Sound → Text and poster size → Large**.
- **Hear lossless surround sound.** Alder can send Dolby TrueHD and DTS-HD to compatible audio equipment. When direct output fails, Alder decodes the same track on the TV.
- **See Letterboxd scores in Alder.** Show a film’s Letterboxd rating beside IMDb or on its own. Add a free **MDBList key** to use Letterboxd. **Settings → Profile → Ratings**.
<!-- Detail: whats-new/episodes.webp -->
- **New episodes at a glance.** A **+1** on a series poster means one episode came out since you last watched. Count aired episodes left in the season or turn badges off. **Settings → Profile → New episode badges**.
- **Use Alder in Arabic.** Read menus, buttons and settings in Arabic. **Settings → Language → App language → العربية**.
- **Send a crash report from your TV.** If Alder crashes, you can send a report the next time you open it. The report leaves out your account details.

### Easier to use

- **Home opens in half a second.** **Continue** shows right away, even after a night off, and background pictures come in faster.
- **The sharpest picture, first.** Press Play and Alder picks the sharpest copy your TV can show, not the first one an add-on lists. Your language and quality choices still come first. The **Add-on's order** choice is now called **Any release**.
- **See the updated My Alder.** The README shows how title details appear above the posters.
- **More space in My Alder.** The title and its details have more room below the filters.
- **Brighter art in My Alder and Discover.** The title you select lights up behind its name, and the posters stay easy to see.
- **See more in Discover.** Above the posters, see a title's year or run, genre, seasons and ratings, like in **My Alder**.
- **See more in My Alder.** See a title's year, genre, seasons and ratings. If you add it on this device, see the date too.
- **See Alder in action.** New pictures in the README show Home, Search, My Alder, and the player on a TV.
- **A cleaner look from Home to playback.** Browse with consistent poster cards and smoother transitions. See more of the picture behind the player controls.
- **Find your saved titles in My Alder.** **My Alder** puts your list in a poster grid you can filter by **Genre** or **Year**. Alder asks before removing a title.
- **Put your favorite tabs first.** Show, hide or reorder tabs, including tabs from your add-ons. **Settings → Profile → Tabs**.
- **Change streams and keep your place.** **Change stream** leaves the picture visible while you choose. The new stream picks up at the same point.
- **Compare streams before you press Play.** Check file size, audio format, seeders and debrid status. You can also show the original listing. **Settings → Streams → Source list → As the add-on writes it**.
- **Get to the right title faster.** **Search** puts closer matches first. Type “Matrix” and **The Matrix** appears ahead of the short film called “Matrix”.
- **Find subtitles that match your video.** Alder puts matching subtitles first. Choose **Gray** when you want softer text in a dark room.
- **Keep your place in Movies and Shows.** When you return to a row, the poster you left is still in focus.
- **Find what’s new in Alder.** The release notes show sharper TV pictures, full titles and settings paths.
- **Know what to try when a stream fails.** Alder names the add-on or service that failed and suggests a next step.

### Fixes

- **Full row names.** **More like** rows show the whole movie name, and long row names end with a whole word instead of stopping mid-word.
- **Keep your audio language.** **My language first** tries your language, then English. Select **Settings → Picture & Sound → Fallback audio language** to try another language before English or turn fallback off.
- **Keep your watch progress offline.** Alder saves where you stopped on the TV and sends it to Stremio again when it can connect.
- **Resume from the same spot.** **Continue Watching**, the title page and the player now use the saved position. This also works if you press **Play** before the title page finishes loading.
- **See Skip intro on more episodes.** The button appears on more anime and MKV videos. It can also reappear when you go back into the intro.
- **Keep browsing when an add-on fails.** One failed add-on can no longer clear **Home**. Adding an add-on also keeps your existing list intact.
- **Fewer pauses on large 4K files.** On TVs with enough memory, Alder can keep up to 200 MB of video ready to play.
- **See why an add-on found no sources.** The source list shows which add-ons came back empty and what happened.
- **Stay on the same stream through short dropouts.** A brief network interruption gives the current stream a chance to recover.
- **Load more subtitle files correctly.** Alder handles subtitles from SubDL and OpenSubtitles, subtitles in ZIP files, and Arabic, Polish and Russian text more reliably.
- **Stay paused when you come back.** A video you paused stays paused when you leave Alder and return.
- **See the right Watch Next items on Google TV.** The row follows the active profile. Alder also keeps its channel logo and shows a clearer launcher icon.
- **Open Alder on older TVs again.** Fixed a startup crash on Android 6 and 7 and reduced memory use on older devices.
- **Get the right 4K label and source.** Wide 4K films show **4K**, and **Best picture** can choose a 4K source even on TVs that report a lower resolution.
- **Keep locked profiles behind their PIN.** Alder asks for the PIN when you enter a locked profile from the profile picker.
- **Keep sign-ins tied to this TV.** Android backups exclude Alder profiles, sign-ins and PINs. Sign in again when you move to another TV.
- **Reopen Alder after switching back to an older build.** Fixed a startup crash when Alder reads a profile saved by a newer build.
- **Keep Search results steady as add-ons reply.** Visible posters load first. If a poster still fails after a retry, its card shows the title name.
- **Keep remote focus when the screen updates.** Focus stays on the title page while its details refresh. Removing the last **Continue Watching** poster moves focus to the next row or the top bar.
- **Keep Discover results in step with your filters.** Fast filter changes show the latest results. Larger text leaves room for the filter bar, and Right works across **Discover** and **My Alder** filters in Arabic.

## 1.3.1

### Fixes
- **Alder.apk download.** The release file uses the Alder.apk name.

## 1.3

### New
<!-- Spotlight -->
- **Alder in your language.** Alder shows menus, buttons and settings in Spanish, Portuguese, French, German, Hindi or Italian. Alder uses the TV language. To change it, select **Settings → Language → App language**.
<!-- Spotlight -->
- **Trailers on the title page.** Select **▷ Trailer** on a movie or show to play its trailer. Alder does not add trailers to your watch history.
- **Subtitle colors.** Choose White, Yellow, Cyan, Cream, or Warm white in **Settings → Subtitles** or while you watch in **Audio & subtitles**.
<!-- Spotlight -->
- **Live TV and sport.** If your add-ons have TV channels, sport or events, select **Live** at the top. Select a channel to play it. To choose a source, hold OK.
<!-- Spotlight -->
- **Directors and cast.** See directors and lead actors on the title screen. Select a person to see their other works. A label shows the title and year of the focused poster. Select **ⓘ** to see the full story and all cast members with portraits.
<!-- Spotlight -->
- **Chapter markers and chapter snap.** See chapter marks and intro marks on the progress bar. Press Up on the bar to jump between chapters.
<!-- Spotlight -->
- **Clear dialogue.** Turn on **Settings → Clear dialogue** to boost voices above music and loud effects on TV speakers. You can also turn it on while you watch.
- **Foreign audio subtitles.** Alder can start subtitles automatically only when the audio is in a different language. Select **Settings → Subtitles → Foreign audio only**.
- **Still watching?** If you do not press a remote button for 3 episodes, Alder stops before the next episode. Select **Play** or **Exit to Home**.
- **Sleep timer.** In the player, select **Audio & subtitles**, then select **Sleep**. Choose **After this episode** or **In 60 min**.
- **Mark episodes as watched.** Hold OK on an episode in the episode guide. Select **Mark as watched**, **Mark as unwatched**, or **Mark previous episodes watched**. Hold OK on a season button to mark all episodes of that season.
- **New episode tags.** A tungsten tag shows on Continue Watching when a new episode is available.
- **Protect unreleased episodes.** Alder shows the air date for future episodes and disables playback until they air.
- **Default tab.** Choose which tab opens when you start Alder. Select **Settings → Profile → Default tab**.
- **Show or hide tabs.** Turn tabs on or off in **Settings → Profile**.
- **Featured rows on Home.** Show top recommendations and popular titles below Continue Watching. Turn on **Settings → Profile → Featured on Home**.
- **Hide rows.** Hold OK on a title in a row, then select **Hide row**. To put it back, select **Settings → Profile → Hidden rows**.
- **30 GB file limit.** Select **30 GB** in **Settings → Largest file**.
- **Blur episode thumbnails.** Turn on **Settings → Profile → Blur episode thumbnails**. Alder blurs pictures of unwatched episodes to prevent spoilers.

### Easier to use
<!-- Spotlight -->
- **House Lights logos.** Alder uses the tungsten mark on the TV banner, transparent app icon, and small transparent logo. The profile picker and Settings headers use vector art.
- **Content ratings on the title page.** A badge shows the content rating, for example PG-13, R, or TV-MA, before the year.
- **Compact Up next prompt.** The Up next card uses a smaller width, smaller text, and a single Next episode button.
- **QWERTY Search keys.** The Search keyboard uses QWERTY letter rows. The microphone icon stays dim until voice search is available.
- **Audio and subtitle tabs.** Select **Subtitles**, **Audio**, or **Sync & Style**. Active, preferred, and recent tracks appear first. Adjust subtitle sync in the panel.
- **Clearer title page.** Cast names stay clear in dark glass capsules.
- **Clearer menus.** Add-on lists, Search, and choice menus use glass that is easy to read.
- **Clearer player controls.** The control bar shows more video. Player tags and panels use dark glass.
- **What's new showcase.** The update screen shows important changes first. Select **See all changes** to read the full list.
<!-- Spotlight -->
- **Direct play.** When you select Play, Alder starts the video directly. A progress indicator shows while Alder finds the best source. To see all sources, hold OK.
<!-- Spotlight -->
- **Cinematic video start.** When you select Play, Alder shows the title art and bottom controls immediately. The progress bar pulses with warm light while Alder connects to the source, and the video fades in smoothly.
- **Format and debrid badges in the player.** Open the player controls to see badges for resolution, Dolby Vision, HDR, Dolby Atmos, DTS, audio language, subtitles, and your debrid service below the title.
- **Faster access to Audio & subtitles.** Press Left once from Play / Pause in the player to open **Audio & subtitles**.
- **Live subtitle sync.** Adjust subtitle delay with Left and Right while the video plays. This works for embedded subtitles and add-on subtitles.
- **Close player controls.** Press Back to close the controls while the video plays. Press Back again to leave the player.
- **Exact subtitle remembered.** When you play a video again, Alder uses the exact subtitle track that you selected before.
- **Update notification dot.** A dot on your profile avatar shows when a new version of Alder is ready.
- **Install an update from the profile menu.** Select your profile avatar, then select **Install update**. Alder installs version 1.3 over version 1.2.
- **Faster update checks.** Alder checks for new releases every 4 hours instead of once a day.

### Fixes
- **Subtitle language list in Audio & subtitles.** All add-on subtitle languages appear under Subtitles. Quick sync sits below the list so remote focus moves smoothly.
- **Up next episode card.** When credit times are available, Alder shows Up next only after the credits start. The fallback starts in the final 15 to 25 seconds.
- **Skip intro button.** Alder reads MKV intro chapters first. Alder filters IntroDB segments with low confidence and stops false prompts at the start of a video.
- **Remote focus and scroll in Audio & subtitles.** When you select a track, remote focus stays on it and the list keeps its position. The list moves smoothly and stays in its panel.
- **Smoked glass overlay in Audio & subtitles.** The Audio & subtitles sheet uses the Alder smoked glass recipe for high contrast over video.
- **Cleaner title page.** The light around **Play** and **Resume** sits in the center. Cast names stay inside the screen margins. Action buttons align in the center.
- **Install on Fire TV.** Alder installs on Fire TV and Fire OS devices without a package parse error.
- **Support older TV devices.** Alder supports Android 6.0 and Fire OS 6 devices, such as Fire TV Stick 4K.
- **Cleaner player controls.** The audio, subtitle, format, and debrid badges sit in one row below the title, and the top progress bar no longer appears while you seek.
- **Back button on Android 16.** The Back button closes panels and player controls correctly on Android 16.

## 1.2

### New
- **Sources in your language.** Select a language above the source list. Alder shows only the sources in that language.
- **All audio and subtitle languages.** Select them in **Settings**. Each profile keeps its own languages.
- **Alder keeps your player choices.** The next episode starts with the audio and the subtitles that you selected.
- **Remove titles from Continue Watching.** Hold OK on a title. To put it back, select **Settings → Profile → Hidden from Continue Watching**.
- **See the debrid service.** The source list and the player show the service, for example **RD** for Real-Debrid.

### Easier to use
- **Help when there is no source.** Alder tells you why. Scan the QR code to set up the add-on on your phone. Then select **Try again**.
- **See your subtitles quickly.** The player shows the audio and the subtitles that play.
- **What's new after each update.** To read it again, select **Settings → About → What's new**.

### Fixes
- **Fixed sources that did not show.** Add-ons with an http:// address work. Some add-ons do not block Alder now. Dolby Vision sources show on all TVs.
- **Fixed skip forward.** Some movies, for example .ts files, do not start again from the beginning.
- **Fixed empty pages.** When an add-on gives no details, Alder uses the next add-on. All AIOMetadata catalogs show.
- **Fixed sign-in problems.** A profile stays after Stremio signs it out. Alder tells you when 2 profiles use the same account.
- **Fixed updates on Fire TV.** Alder does not stop during an update.
- **Fixed language problems.** Subtitles and audio tracks match in all add-ons.

## 1.1

- Each profile keeps its own streaming add-ons. Add-ons that you add or remove in Stremio show in Alder on the next page.
- Continue Watching shows correctly when Home opens for the first time.
- The **Audio & subtitles** panel in the player opens correctly.
- In **Search**, the selected poster is no longer cut off at the top.

## 1.0

- **Press Play and it plays.** Alder picks a good source and starts it. Hold OK on **Play** to see every source.
- **Automatic fallback.** When a stream fails, Alder tries the next one from the same second.
- **Only what your TV can play.** Alder checks your TV for 4K, HDR, Dolby Vision, HEVC, AV1 and DTS. It hides files that the TV cannot play.
- **Profiles.** Up to 5 profiles, each with its own Stremio account. A PIN is optional.
- **Stream preferences in plain words:** **Best picture**, **Balanced** or **Fast start**.
- **Series.** The next episode keeps the same release and quality. **Skip intro** is built in.
- **Continue Watching on the Google TV home screen.**
- **Frame-rate matching.** The TV changes to the film's frame rate.
- **Sync with Stremio.** Watch progress matches your phone and computer.
- **Updates.** Alder finds new versions on GitHub and installs them.
