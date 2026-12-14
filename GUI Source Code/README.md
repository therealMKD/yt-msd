# Yt-msd GUI Readme

This is the full readme for the GUI version, with information on every single feature inside of yt-msd. For the CLI readme, go back to the main readme, at the bottom.

>[!WARNING]
>I'm currently in the process of a few minor updates, along with other stuff. Because of that, this readme is not complete, and some information may be subject to change. This warning will be removed once the readme is finished. I'm writing this readme by hand, because I refuse to use AI for my docs (ironic since the program is vibe coded), so bear with me. I'm also currently waiting on my winget package to be accepted (So far it's been a month and counting). This HAS been updated for the 3.5 update. I'm currently operating under "whenever I feel like it" for README updates. I dislike making readmes, so that's not very often.

## Table of Contents
This is the main table of contents, these main sections also have their own tables of contents for subsections.

[Installation](#installation)\
[Youtube Search and Download Features](#youtube-search-and-download-features)\
[MP3 Renamer](#mp3-renamer)\
[Local File Features](#local-file-features)\
[Yt-msd Sync Chains](#yt-msd-sync-chains)\
[Settings and Config](#settings-and-config)\
[Troubleshooting](#troubleshooting)

# Installation

[Exe Version](#exe-version)\
[Musicbee Plugin](#musicbee-plugin)

## Exe Version
Go to [releases](https://github.com/therealMKD/yt-msd/releases/latest) and download `yt-msd-setup.exe`.\
Once it is downloaded, double click to run it, and start the installation. If windows gives you a warning, you can safely click "Run Anyway". There is a virustotal link in the releases if you want to be sure the file is not malicious.

Proceed through the installer, making the choices you want. **If you plan to use the MusicBee plugin, I would recommend not changing the default installation path.**

By default, the program will be installed to `C:\Users\[your username]\%AppData%\Local\yt-msd\`. You can launch it through the start menu, or by running `yt-msd.exe` in the installation directory.

To uninstall the program, find it in Program Files, or in Settings, and click uninstall.

**On first run**, yt-msd will ask you to allow it through firewall. This is necessary for sync to work, and you will ALWAYS receive that popup on program start if the firewall rule doesn't exist. Additionally, yt-msd will also use `winget` to install yt-dlp, which is required for Youtube searching and downloading. If you have yt-dlp installed somewhere else, (e.g. chocolatey) yt-msd will not find it, and will install a duplicate version with winget.

Because of this, I would recommend against manually installing yt-dlp, and let the program manage it automatically. On each start, it will also check yt-dlp's github repo, and update yt-dlp if necessary.

If something isn't working, check [Troubleshooting](#troubleshooting).

## Musicbee Plugin
Reference the [Plugin's Readme](https://github.com/therealMKD/yt-msd/tree/main/MusicBee%20Plugin#readme) 

# Youtube Search and Download Features

[Search](#search)\
[YouTube Streaming](#youtube-streaming)\
[Download](#download)

The main feature of yt-msd is obviously the fact that it can download music from youtube, as well as search youtube inside the app. Yt-msd also has the ability to play youtube videos (or youtube audio, to be precise) from inside the app as well. This means you don't need to download your music if you don't want to, you can play from a youtube playlist if you want. 

As is said in many other places though, yt-msd is not an advanced music player. It can change the volume, shuffle (with history so you don't get repeats), and stop after current. However, a real music player can do so much more, like equalization, local playlists, advanced tagging, album covers, etc, etc. I recommend MusicBee as your normal music player, it's what I personally use and yt-msd has a plugin to integrate with MusicBee. 

## Search
The main section of the window, right in the center, is where search results show up. Directly below that, is the search bar.

<img width="1127" height="633" alt="image" src="https://github.com/user-attachments/assets/22375c66-6b57-4828-8114-ebe395119c4f" />

Referring to the image I've so beautifully highlighted, you can see the four following things:
- **Red:** This is the results area. It is the only un-collapsible pane in the app. This is where your search results show up, and where you can add videos to the download queue, or play them.
- **Blue:** This is the search bar. You can either put search terms in here to search Youtube, as you can see I've done, you can put a video link here (Which will return that video only), and you can also put a **public or unlisted** playlist link here.
- **Green:** This is the playlists button. Any playlist you've searched will be saved here, for future use. You can paste a link inside the menu to save it, and that link will be automatically parsed to the playlist's name. Note that Google recently changed things and yt-dlp can now only fetch 100 videos at a time. Playlists longer than 100 videos will take longer to fetch, because they have to be fetched in batches of 100. **A 400 song playlist will take 4 times longer than a 100 song playlist. This delay is normal.**
- **Purple:** These are the Youtube link buttons. The one at the very top will open the Youtube search, or the playlist, on Youtube. The ones by each video will open that video on youtube.

**If youtube search fails, try again. If it still fails, check [Troubleshooting.](#troubleshooting)**

Common things that can cause it to fail (Summary of what you'll find in troubleshooting):

Low system resources can cause search to take a long time. This can be either low hardware resources, like low ram or low available CPU. It can also be low internet bandwidth, if you're downloading something in the background.\
Age restricted searches will cause a `Search Failed. Check your internet connection` error. Yt-msd browses youtube like a guest, so it can't see anything a non-age-verified account can't see. Modify your search terms, take out any mature words.\
Searches with too many key words, or single, obscure key words will often return 0 results. Try adding the artist's name, or deleting any words you don't absolutely need.\
Occasionally, Youtube will hand yt-dlp a video that doesn't have a duration, or a video that results in a 404 page. Yt-msd has handling for this, and will automatically fetch a video to replace it, showing `Result without channel detected - Re-fetching...`. This has become more common recently, it's not a yt-msd error.

## YouTube Streaming
Yt-msd has the ability to stream Youtube audio without needing to download anything. This uses the same playback controls as local files, and doesn't save anything permanently on your computer.

<img width="1124" height="800" alt="image" src="https://github.com/user-attachments/assets/55b5827f-5ae8-479c-b480-c63d064a41eb" />

Again, referring to the highlighted image:
- **Blue:** This is the thumbnail for the video. Clicking anywhere on this thumbnail will fetch the video's audio stream and start playing it. Hovering over this thumbnail will cause a play button to appear, but I can't get windows to screenshot it so you'll just have to imagine it's in the picture.
- **Green:** This is the currently playing video, and as you can see, it has a green border around the thumbnail. Pausing the stream will turn that border yellow, and the border disappears when the stream finishes.
- **Red:** This is the volume bar, going from 0% to 150%. It controls the volume. You can type in the number area to put a specific value in. Double-clicking on the volume will reset it to 100%. The slight delay you might hear when changing the volume is due to VLC being slow, I can't do anything about it.
- **Purple:** These are the playback controls. The centered button is Pause/Play. When a track finishes, it turns into a restart button, which restarts the ended track from the beginning.\
  On either side of that are the previous/next track buttons. As it says on the tin, they either go back or forward tracks.\
  The second from the right is the shuffle button. This toggles shuffle, or random play, on and off. Yt-msd saves the previously played tracks so you can go back while shuffling, and also not get duplicate tracks when shuffling.\
  The far right button is the stop after current button. It has 3 states, which are switched through by clicking on it.
  - Off is when it is not highlighted at all. It doesn't do anything in this state.
  - Once is when it is highlighted in grey. It stops the currently playing track, then turns off.
  - Always is what is shown in the screenshot: highlighted in red. It always stops the playing track.
- Not highlighted, but also important, is the status bar. This is the text right below the MP3 renamer toggle, and above the volume bar. This tells you everything yt-msd is doing: What stream it's playing, what it's fetching, download progress, and sync actions. The currently playing stream will ALWAYS be shown closest to the left of the status bar.

Yt-msd will prefetch the next track when the current track has 30 seconds or less remaining. This will remove any fetching wait time, but only applies to the next track. Manually switching tracks will cancel this. This does not apply to shuffle.

If you have a track paused for a long time, it's stream will expire, and yt-msd will lose the playing progress. When that happens, the status will show "Re-fetching". It will re-fetch the stream and continue from the previously paused point.

**If youtube fetch fails, try again. If it still fails, check [Troubleshooting.](#troubleshooting)**

Common things that can cause it to fail (Summary of what you'll find in troubleshooting):

Low system resources can cause stream fetching to take a long time. This can be either low hardware resources, like low ram or low available CPU. It can also be low internet bandwidth, if you're downloading something in the background.\
Age restricted videos will not play, and will cause a `Search Failed. Check your connection or URL` error. Yt-msd browses youtube like a guest, so it can't see anything a non-age-verified account can't see. You'll have to find a different video.\
Yt-msd relies on VLC to play streams. VLC is annoyingly slow, mostly due to Windows Defender. On startup, you'll often see `Starting the player, please wait...` when you try to fetch a stream. I can't do anything about this, you just have to wait. 

## Download
The main feature of yt-msd, and the original reason I made it, is obviously to download music from Youtube. Being able to queue up downloads and have threaded downloading is nice, but the real time saver happens in the [MP3 Renamer](#mp3-renamer).

<img width="1122" height="710" alt="image" src="https://github.com/user-attachments/assets/a365edbd-6e7b-4ee0-ae9f-401d5f6796ed" />

Another highlighted image:
- **Yellow:** This is where you select videos to be added to the download queue (Red). You can click "Queue All" at the very top to select an entire playlist, like I have. Searching something else keeps whatever you've added to the download queue.
- **Red:** This is the download queue. It stores every track you're going to download, and shows it's status when you're downloading. Each entry has a delete button on the right side, to remove it from queue. You can also click "Clear" (Purple) to clear all tracks if you haven't downloaded any, or all downloaded tracks FIRST, then all un-downloaded tracks, if you've started a download. Tracks will be downloaded in the order listed, top to bottom. As tracks are downloaded, they'll lose their grey border, and get a check beside them.
- **Purple:** These are the download control buttons. "Download All" downloads all. When a download is in progress, it changes to a cancel button, which will stop running downloads. Note that this will leave download residue, and any already finished tracks. "Clear" has been described above.
- **White:** This is the download path, where your tracks will be downloaded. The left folder button opens File Explorer, so you can browse to a location instead of pasting a path. The right folder button opens this path in File Explorer, so you can do things to your files. This path is also a dropdown menu, with recent paths saved for quick access.
- **Blue:** This is the format options, and the MP3 renamer toggle. Format can either be MP3 or M4A, and downloaded files will match that format. Bitrate is how high quality the audio is. Keep in mind that this is youtube, so the files are already compressed. Bitrates over 128 don't make a difference. For information about the renamer, check out [MP3 Renamer](#mp3-renamer)
- **Green:** This is where the download status will show up. Progress on tracks will show up here, with the percentage of completion.

Yt-msd supports parallel downloading, limited only by your internet and your CPU. This can be changed in settings, as you can see.

<img width="976" height="661" alt="image" src="https://github.com/user-attachments/assets/13075191-077f-4b32-98ab-ed61f805379e" />

The red highlighted option controls how many songs will be downloaded at the same time. If your internet is slow, this might not be any faster than downloading one at a time. I would recommend not exceeding the amount of threads your CPU has. You can see this number by going into Task Manager and looking for "Virtual Cores" in the Performance > CPU tab. In my case, I have a 13900K, so I wouldn't want to exceed 32 threads. 

High end CPUs can probably handle higher values better than low end CPUs, so this is just a recommendation rather than a hard cap. 

Also important is the blue box, "Add the channel name when a title has no artist". This detects when a video doesn't have the artist in the title, and adds the channel name to compensate. This saves a lot of time in renaming, but if you aren't careful with what videos you pick, it will cause more work for you. If it's causing problems, you can turn it off here.

# MP3 Renamer

[Basic Use](#basic-use)\
[Auto Mode](#auto-mode)\
[Normalization](#normalization)\
[How the renamer works](#how-the-renamer-works)

Once you've downloaded your music files, you probably don't want their filenames to stay the same as the video names. I recommend you use lyric videos for your music, for two reaons:\
First, lyric videos will ONLY have music and no other sounds (A lot of music videos have extra sound), and second, they are more likely to be named correctly.

What is correctly? Well, it's a file named "Artist - Title.mp3". Artist goes first, because then the files are grouped correctly regardless of whether you use metadata or not. However, it's not always possible to find a youtube video of a song that has the correct title, and often there will be extra stuff tacked on, like (Lyrics), or (Official Audio). Additionally, any music player worth it's salt will support reading ID3 tags, instead of falling back to a title. Having a tagged file is greatly preferred, but manually adding tags is even more tedious than manually renaming songs. 

Therefore, instead of making you use a separate program to correctly name and tag files, I built an integrated renamer to quickly rename files to Artist - Title, and automatically tag them, as well as normalize them (make them all the same volume), and trim silence off. 

If you want more detailed tags than just Artist and Title, then I would recommend using a 3rd party tagger. MusicBrainz Picard works extremely well, and even supports recognizing music with no title. In yt-msd's case, MusicBee, the intended music player to be used with the program, automatically fetches album art, so all that is really needed is the artist and title. Since a custom script can be run on download finish, you can even use that feature to auto-launch your tagger of choice.

## Basic Use

To use it, simply check the box underneath the format dropdown:

<img width="205" height="24" alt="image" src="https://github.com/user-attachments/assets/b0ca816b-462b-4e11-a9bc-9bab1f22952f" />

When the box is checked, the renamer window will appear once the entire download queue has been finished. 

<img width="972" height="505" alt="image" src="https://github.com/user-attachments/assets/20e63b6b-a816-4fbc-ad24-d25f40019b78" />

The renamer will open in the selected music download directory, which, as you can see, is shown in the renamer window. You can also see the amount of threads used for renaming (This can be changed in settings), and the amount of renamable files found.

The program will automatically skip files that already have ID3 tags, so it is not necessary to put new files into a separate folder before renaming and normalizing them, since already processed files will be skipped.

Ideally, you never have to manually rename any of the files. However, the success rate of the renaming algorithms is determined by the videos that you choose. Like I said earlier, if you choose lyric videos, renaming will be a much faster process. The algorithm attempts to recreate "Artist - Title" using the filename, as close as possible. Once it has the Artist - Title, it uses that to correctly fill the respective ID3 tags on the file. 

As of the 3.5 update, you can also safely use videos directly from the artist that only have the song's title as the video title. Yt-msd runs the renamer's artist absent check on the downloaded files, and if it doesn't detect an artist, it will automatically append the channel name before the title as the artist. **If this causes problems, there is a setting to turn it off (see [Normalization](#normalization)).** This feature will give you titles that won't need to be manually edited if the channel name is `[Artist name]`. It will break if the channel's name is `[Artist name] Topic` or `[Artist name] - Topic`.

There are two possible states that a file can be in, and two possible sets of options.

First is the "No Artist" state. If the program cannot find a "-" or equivalent separator, it assumes that the artist is not in the title, and only the title is present.

<img width="912" height="152" alt="image" src="https://github.com/user-attachments/assets/23aa95f1-83e0-478a-90fe-97464874c94a" />

In this state, the program asks you to input the artist's name. 
You can also type `n` to enter the full name (Artist - Title) if the algorithm messed up the title, 
`s` to skip (Skipped files will be repeated at the very end), 
`prev` to go back, if you fat fingered the previous title, 
or `AUTO` to turn on auto mode (More about this later).

The second state is the "Complete Title" state. This is when the algorithm CAN find both an artist and a title, and asks you to confirm if it is correct.

<img width="957" height="152" alt="image" src="https://github.com/user-attachments/assets/87ae148c-df2c-45cf-8ca0-0f74baf7f554" />

As you can see, the algorithm successfully stripped all excess off the title, and gave a clean Artist - Title. To continue from here, you can just press enter to accept. Additionally, you can:\
- Input `f` to flip the artist and title (Linkin Park does this a lot, with their videos being named "In the End - Linkin Park", for example)
- `s` to skip (Again, skipped songs will be repeated at the end)
- `prev` to go back one song, if you fat fingered it
- `AUTO` to turn on auto mode.

Once you've reached the end of the files to be renamed, you will be given the option to redo skipped songs: 

<img width="584" height="47" alt="image" src="https://github.com/user-attachments/assets/f53583d7-6181-4769-baf4-0e582d54c845" />

If a song errors, and renaming fails for some reason, that song will be considered skipped, and will also show up here. If you don't want to redo the skipped files, you can just enter `n` to this prompt.

Once you've completed all the songs, and redone (or skipped) any skipped songs, you will be asked if you want to run normalization and silence trimming. Normalization changes the volume of all tracks to be the same. It does NOT edit any actual sound, it just applies a gain correction across the entire track. This IS a lossy change, but the actual song is unchanged apart from it's volume. Silence trimming removes silence from both sides of the song.

**NOTE: Because normalization only applies a trackwide gain, based on a whole track LUFS measurement, there will still be tracks that will sound louder than one another. This is because every song is different, and loudness normalization only equalizes the AVERAGE sound over the whole track. To make every song sound truly the same, I would have to implement an actual waveform adjustment, which would change the underlying music's sound. The current implementation is "as good as it gets" without making the music sound different. In theory I could do some fancy multizone gain adjustment, but this would be very complicated to make good, and would also be a lot of work for a relatively small improvement.**

If you do not want any of this, you can turn it off in settings:

<img width="381" height="78" alt="image" src="https://github.com/user-attachments/assets/c53d1dec-e040-462d-9f03-03e0bb42b124" />

By default it is on ask, which will give you a `y/n` prompt in the renamer window. If you turn it off, it will go straight to the end screen after finishing all the renaming.

## Auto Mode
This is a feature intended to save time if your playlist is mostly made out of correctly formatted videos. It can be enabled at any time by typing `AUTO` in the rename box, or through settings:

<img width="319" height="25" alt="image" src="https://github.com/user-attachments/assets/02cfa46c-ba3f-4de2-8f41-cc97f0d0c4a4" />

Auto mode will ALWAYS ACCEPT tracks that match the `Artist - Title` format. It will ALWAYS SKIP tracks that do NOT have that format. (It will skip state 1, and accept state 2). 

Just like with normal skipping, you will be able to manually go through any skipped tracks at the very end. Because the algorithm doesn't always get predictions right, only use this mode if your playlist has very clean titles.

## Normalization 

The entire right column of the settings menu lets you change the normalization and silence trimming. Here's exactly what it all does:

<img width="982" height="669" alt="image" src="https://github.com/user-attachments/assets/9cdb54ad-a3e0-430e-b8a7-db5a8daeddf4" />

At the very top, you can change how normalization works in the renamer. By default this is set to "Ask", which will give you a `y/n` query at the end of renaming. You can force this on, or off with this setting, so you never get asked.

The checkbox below will automatically turn on [Auto](#auto-mode) mode, without you having to manually activate it with `AUTO` in the renamer window.

Directly below that is the toggle for appending channel names to videos that don't have titles. It is recommended to keep this on, unless the feature is causing problems. Note that this will resolve almost all artist direct titles, since most of those videos will be formatted as `Song Title (Official Audio)` with just the artist name as the channel. `Artist - Topic` channels will break this though.

The checkbox at the bottom of this section turns silence trimming on or off. This detects silence and automatically removes it. You can also increase the number in the silence padding box to add silence back onto the files, after the original silence has been removed. If you don't have a music player that can add silence in-between files, I would recommend setting this to `0.5`. 

The normalization thread box determines how many threads normalization and silence trimming will use, or how many files can be handled simultaneously. I would recommend setting this to a maximum of 2 less than the amount of virtual cores your CPU has.

The loudnorm/EQ override box allows you to add or change the loudnorm and equalization commands. You will be unable to edit this box until you have turned it on. This allows you to manually override the loudnorm command, and add an equalizer pass, or any other ffmpeg commands you want. This will be placed OUTSIDE of the silence trimming argument, so editing this will not remove silence trimming (unless you un-check the box of course)

## How the renamer works

First of all, the renamer gets it's folder from the main program. This folder is the download path, where your files just got downloaded. On open, it scans that folder and looks for **untagged** files, matching the correct format.

If a file is NOT an `.mp3` or `.m4a`, OR the file has tags (Artist, Title, Album, etc.), it will not be listed. Subfolders are NOT scanned.

Downloaded files originally get their video title, as verified by yt-dlp. If that original title contains an illegal windows character, it will be changed by yt-dlp into a safe ASCII equivalent.

Once it has identified the files needing to be tagged, it calls `clean_youtube_title` on each file, alphabetically sorted by filename.

That function runs the following steps on the title, in order:
1. Convert all dashes into `U+002D`, or the "Minus Hyphen" `-` character. This includes `U+2010`,`U+2015`, the em dash (`U+2014`), plus (`U+002B`) and dual hyphens.
2. Convert all vertical bars into `U+007C`. This includes characters like `U+00A6` (broken bar), `U+2502`, `U+2310` and `U+2503`.
3. Convert fullwidth colon (`U+FF1A`) into normal `U+003A`. Convert all single quotes and backticks into `U+0027` and all quotes into `U+0022`.
4. Bracket masking: Separators inside of brackets are preserved, so they don't disappear when brackets are removed.
5. Colon turns into separator (`-`). Solves `Artist: Title` case.
6. First pipe becomes separator (`-`). Any sequential pipes are removed, as well as all characters after them. Solves `Artist | Title | Official Video`
7. Space normalization around separator (`-`). Any extra spaces are removed, to one space on either side. (` - `)
8. Any sequential separators (`-`) are removed, as well as any characters after them. Solves `Artist - Title - Official Video`
9. Separators inside of brackets are unmasked.
10. Non-romanized title solving. If the TITLE portion is not romanized, the renamer looks for brackets, and attempts to solve as `Artist - <Native Title> [Romanized Title]`. Brackets remain, but will be removed later.
11. Any artists besides the first listed artist are trimmed. Separators are `&`, ` x `, ` X `. Solves `Artist 1 X Artist 2 - Title`
12. Bracket removal. All brackets are removed (`([{}])`). Paired brackets are removed first. If the title is non romanized, content inside the first set of brackets is preserved. If title IS romanized, content inside brackets is removed. Solves `Artist - Title (Official Audio)`
13. Garbage word removal. A flat deletion of: `hd, version, original, official, 4k, uhd, upgraded, upscaled, remastered, lyrics`. Very few song titles contain any of these words. Solves `Artist - Title Lyrics`
14. Featuring cut. Any characters after `ft, feat, featuring` is removed. Again, very few song titles are affected by this. Solves `Artist - Title feat Artist 2`
15. Hashtag removal. Hashtags (`#`) and any characters attached after them are removed. Solves `Artist - Title #Coachella2026`
16. Double quotes removed. At this point, they should all be the ASCII `U+0022`, but non ASCII quotes are rechecked here, just in case.
17. Contractions (`Don't, Can't, Won't, etc.`) are protected from removal. This prevents their single quote from being deleted in step 20.
18. Single quote title solving. With Kpop especially, it's often hard to find `Artist - Title` videos. Instead, they are often `Artist 'Title'`. If no separator exists, the first group of single quote enclosed characters become the title. Solves `Artist 'Title'`
19. Paired single quotes are removed, keeping their content.
20. Unattached single quotes are removed, except those touching a letter.
21. Contractions masked in step 16 are unmasked
22. Emojis and symbols (like dingbats) are removed. This can sometimes fail, it's wrapped in a try block.
23. Whitespace is shrunk to a single space wherever applicable.
24. Multiple artist outlier handling. Removes anything in the artist block after a comma. Solves `Artist, Artist 2 - Title`
25. Illegal windows characters are replaced with a space, and then whitespace collapse is run again.

All of that happens almost instantly, to give you the suggested title. If you use the `f` command, all of this gets re-run on the flipped title.

# Local File Features
Yt-msd has the ability to play, modify, and view local files. This all happens on the left sidebar:

<img width="521" height="812" alt="image" src="https://github.com/user-attachments/assets/f00c153f-fd40-49b3-8323-d84595cd1a8d" />

This is pretty self explanatory. At the very top, (Highlighted in green) is the path bar. You can paste a filepath here, or click on the right folder button to browse to a path. The left folder button lets you open this path in File Explorer.

This field is also a dropdown menu that contains recently used paths, so you don't have to browse to them again.

The main portion of the column is the actual file display. When in a folder, all folders and music files will be shown. No other filetypes will appear. At the very top, there is a row named `.. (Back)` (Highlighted in blue) that lets you go back one folder. 

Just like windows, double clicking lets you either enter a folder, or play a track. 

Yt-msd also supports retagging files, as well as a few other actions.

<img width="328" height="143" alt="image" src="https://github.com/user-attachments/assets/229e2f24-4429-4faa-baf7-0c9d1ed18deb" />

When you right click on something, you can see 4 options:
- Play
- Rename from metadata
- Copy
- Delete

These options will also show up on a folder, with the rename from metadata option being greyed out. 

Files and folders CAN be deleted using this menu, or with the shortcut `Del` while a file is selected. Folders can ONLY be deleted if they contain no subfolders or files inside of them.

This window also supports standard Windows selection shortcuts, like holding Shift or Ctrl while selecting multiple things. Copying a file from the local file column will copy it to your clipboard, meaning you can copy a file from inside of yt-msd to then paste somewhere else in File Explorer.

**Rename from metadata** allows the artist and title to be updated while keeping the desired `Artist - Title` format. Clicking this option on a file brings up the rename menu. 

<img width="610" height="170" alt="image" src="https://github.com/user-attachments/assets/d9e9c778-45c2-42eb-96ba-79c21003f6c1" />

This brings up two boxes, for artist and title, so that you can edit each one without worrying about putting the separator in. These boxes will remain separated by ` - ` so they conform to proper naming. Also, on by default, is a checkbox allowing the metadata for the files to be overwritten at the same time as the filename. It is recommended to leave this on, because music players will use the metadata, not the title.

This renaming menu is not limited to one track, you can select as many as you want to rename them in one go:

<img width="608" height="247" alt="image" src="https://github.com/user-attachments/assets/46fd5317-da7e-44a0-8ac3-8f8078f9121c" />

# Yt-msd Sync Chains

# Settings and Config
This is an overview of the yt-msd settings menu. Most of the stuff is pretty self explanatory, and a lot of it also has explanations beside it in the "i" buttons.

<img width="1963" height="1347" alt="image" src="https://github.com/user-attachments/assets/2bf27f16-0c26-4c28-b07e-cffd4d10d970" />

The settings window is divided into five general categories:
- **Appearance (White):** This is self explanatory. Light/Dark/System theme, and 10 accent colors. The top left is your system's accent color. I test everything in dark mode, so light mode might look wierd.
- **Download Settings (Purple):** These settings affect downloads. There are 3 different items in this category:
  - **Custom yt-dlp Arguments:** By checking this box, you can modify the arguments sent to yt-dlp for downloads. Only change this if you know what you're doing. You can refer to [yt-dlp's docs](https://github.com/yt-dlp/yt-dlp/blob/master/README.md) for more information. You can only type in this field if you've checked the box.
  - **Parallel Download Threads:** This is the amount of tracks yt-msd will download at the same time. Limited by your internet speed and you CPU threads. I recommend not exceeding your total threads (Task Manager > Performance > CPU > Virtual Cores) otherwise your computer could hang.
  - **Custom Script on Download Finish:** This lets you put a path in to run a file of your choosing when the download finishes. You can only type in this field if you've checked the box. The program should be able to run pretty much any file type, but to stay safe, I would limit to a .ps1, .bat, .py, or .exe file. Only one file will be run, so that will need to be a launcher if you want multiple things running. On download finish, before running the program, yt-msd will put the download path on your clipboard. You can use the file button on the left side to browse to your file.
- **General Settings (Blue):** This is various QOL features:
  - **Run yt-msd on Windows Startup:** Self explanatory. Will run yt-msd on startup, minimized in the tray. (Or at least it *should* start minimized)
  - **Minimize to System Tray:** Again, very simple. Clicking minimize on the window will collapse to the windows tray, rather than in the taskbar.
  - **Restore Last Session on Startup:** This will restore your last search, playing track, and open local file on startup. Very useful.
  - **Local Folder Auto Rescan:** This controls how often yt-msd rescans the open local folder. Various other actions force a rescan, like finishing a download, or closing MP3 Renamer.
  - **Reset to Default Config:** Restores all values to defaults, removes all saved playlists, local files, download paths, and sync chains.
  - **Sync Chains Manager:** Opens the [Sync Menu](#yt-msd-sync-chains).
  - **Export:** Allows you to export your config, as well as some other stuff, as a zip file to move to a different install. The menu is self explanatory. If you just want to move your config file, it's recommended to do it through Sync, as that allows smart importing rather than a bulk overwrite.
  - **Import:** Allows importing of a zip backup, OR a bare `gui-config.json` file. Importing a bare config will overwrite everything, including sync. Again, it's recommended to use the Sync feature to copy configs.
- **MP3 Renamer Settings (Red):** Modifies the behavior of the renamer feature. For the full writeup of that, check [MP3 Renamer](mp3-renamer), and [Normalization](#normalization)
  - **Normalization after download:** Controls normalization after the renamer finishes renaming. On will automatically normalize, Ask will prompt `y/n` every time, No will never normalize and will skip to the end screen.
  - **Auto Rename without prompts:** Lets you turn on [`AUTO`](#auto-mode) without manually calling it.
  - **Add the channel name when a title has no artist:** Does what it says on the tin. See [Normalization](#normalization) for more details. (Right under where it talks about AUTO mode)
  - **Silence padded at end of file:** Lets you put silence on the END of a track, so tracks don't switch immediately. Most music players have an option to add silence during playback, or crossfade. Probably best to use those features instead of this.
  - **Normalization Threads:** How many files are processed at a time during normalization. I recommend not exceeding your total threads (Task Manager > Performance > CPU > Virtual Cores) otherwise your computer could hang.
  - **Trim Silence from start and end of file:** Toggles whether the normalizer removes junk silence from both ends of the file. If normalization is turned off, this will not run.
  - **Loudnorm/EQ override:** Lets you override the normalization commands, and add EQ if you want. Does not override silence trimming (if you have it on). Don't change this unless you know what you're doing. These are [ffmpeg](https://ffmpeg.org/ffmpeg.html) arguments. You can only type in this field if you've checked the box.
- **Versioning and yt-dlp control (Green):** Shows the information about yt-dlp, and updates. **If you check "Never notify me about yt-dlp updates", yt-msd will MOST LIKELY stop working after a while.** Without yt-dlp updates, yt-msd cannot download, or search properly. Yt-msd checks periodically, but you can also trigger a check manually with "Update with Winget". The bottom right corner shows the yt-msd version. Yt-msd checks for updates every startup. If you click never notify me about yt-msd updates, you will NEVER be notified. The only way to turn it back on is to manually edit the config file.

# Troubleshooting
[General Troubleshooting)](#general-troubleshooting)\
[Known Issues](#known-issues)

> [!WARNING]
Before doing ANY of these troubleshooting steps, check for a newer yt-msd version! If the problem is related to yt-msd itself, chances are that I've found and fixed it already! Also, CLOSE yt-msd and reopen it! If you've had it running for a long time, it could start acting weird.

## General Troubleshooting
If the instructions listed don't fix the issue, create an issue report in this repository. **Please note that the only supported operating system is Windows 11. Linux, MacOS, and older Windows versions are NOT tested!**

### Program won't start
Uninstall and reinstall, getting the latest version from [releases](https://github.com/therealMKD/yt-msd/releases/latest).

### Downloading fails (Repeatedly attempts to download)
Either ffmpeg is missing from the install folder, or yt-dlp is not installed. 
1. Yt-dlp is the one program that has to be installed separately. Open terminal, and run `winget list yt-dlp`. That command should give a result. If the result is `No installed package found matching input criteria`, then install the package with `winget install yt-dlp`. Yt-msd will also install it for you on first run.
   Ffmpeg does not need to be installed at all. Yt-msd ships its own `ffmpeg.exe` and `ffprobe.exe` inside the install folder (`%LOCALAPPDATA%\Programs\yt-msd\_internal`) and points yt-dlp at that copy, so an empty `winget list ffmpeg` is normal and installing ffmpeg from winget changes nothing. If that folder has lost its ffmpeg.exe - an antivirus quarantine, a manual delete - reinstall yt-msd rather than installing ffmpeg.
   Note that yt-msd is designed to update yt-dlp automatically. Google commonly updates youtube, and then breaks yt-dlp.
2. If yt-dlp and ffmpeg BOTH exist, but downloads still don't work, Google probably broke yt-dlp again, and a new release hasn't been pushed yet. Your only option is to wait, since yt-msd is hard coded to look for `yt-dlp.yt-dlp`, so if you use `yt-dlp.yt-dlp.nightly` instead, yt-msd will ignore it. You can expect an update to happen within 24 hours or so. Additionally, the ffmpeg that yt-msd ships is refreshed when yt-msd itself updates, so there is no ffmpeg upgrade to run.

### Youtube Search or playback fails
Yt-dlp is outdated.
1. Because yt-msd automatically updates yt-dlp, first go into settings, and click "Update with Winget" (In the lower right corner). If no updates are found,
2. Wait for yt-dlp to update. Google periodically updates youtube and breaks yt-dlp, and it's usually 24 hours before a new release is pushed. Don't bother trying to use the nightly version, because yt-msd will only use `yt-dlp.yt-dlp` for stability reasons, and will completely ignore `yt-dlp.yt-dlp.nightly`.

### When trying to play a video, the queue constantly skips down and tries to play the next video until it hits the bottom
Yt-dlp is outdated. You're probably on an unsupported legacy version. Update yt-dlp. If you're on an exe version before `RELEASE-3.0`, update to at least 3.0, where yt-dlp is no longer packaged with the program.

### Program freezes, or crashes (After successfully starting)
1. If it's the exe version, it will attempt to generate a `yt-msd-crash.log` file in the same directory as the exe. It will also attempt to create a dialogue box detailing the error. This log will only keep the newest crashes. When you make an error report, include the contents of this log, if one is generated. 
2. The exe version can be run with `--console` to show errors in the background. (Run it by opening terminal in the same folder and using `.\yt-msd-gui.exe --console`)
3. As of 3.5, you can also add the `--trace` tag (You can use both or just one, either way works the same `.\yt-msd-gui.exe --trace` or `.\yt-msd-gui.exe --console --trace`) which shows non-error details. This probably won't help with many issues though, since `--console` already shows errors.
4. No dialog, no log entry, and no traceback means the copy died before it could write one - which probably means yt-msd itself isn't the issue, and something else is the problem. Windows records those events in Event Viewer (Windows Logs > Application, look for an "Application Error" entry for `yt-msd-gui.exe` at that time). If you don't have a log file, look for that entry and put that in your issue report. 
5. Uninstall, redownload, and reinstall if the log points at yt-msd itself, and make sure yt-dlp is updated (follow the instructions in [Youtube Search or playback fails](#youtube-search-or-playback-fails)).

### Renamer errors
If you rename a file, and get a syntax error or similar (Not a `a file named [name] already exists` error), the original video title, or your new title, has an illegal character. Reminder: `?*<>":/\|` are illegal characters for filenames in windows. If the video title has an illegal character, yt-dlp changes it into a different UTF encoding, that looks the same, but doesn't cause a windows error.

For example, the normal question mark, `U+003F` is illegal, but the fullwidth question mark, `U+FF1F` is not. If a youtube video has `U+003F` in the title, yt-dlp will replace it with `U+FF1F`. This can sometimes cause errors in the renamer. Most of the time, manually overriding the whole name will fix it, but in some rare cases, you will have to manually edit the file in file explorer.

### Normalization Errors
It's somewhat common to have errors while normalizing, I think it has something to do with filenames. You can ignore them, because the normalization still completes like it should. (Errors are only important if the end screen shows errors)

If the end screen reports an error, it's probably the file itself. Try a different video, redownload the file, or use a different format. Note that over the past 6 months, I have run over ten thousand files through the normalizer, and I have never seen a single error, so if you find one, make an issue report, because I have no idea how to troubleshoot an error I've never actually had.

### Normalizing freezes the entire computer
You put too many threads for normalization in settings. If the renamer is using your entire CPU, the rest of your computer can't use it, and your pc freezes. Always use 2 less threads than you have. (For example, my 13900K has 32 threads, I wouldn't want to use more than 30.)

### Downloading freezes the entire computer
You put too many threads for downloading. Again, if your computer is using your entire CPU to download, it can't use the CPU for other stuff, and your PC freezes.

### Downloads get really slow, or fail
You are either getting rate limited by Youtube, or yt-dlp or ffmpeg isn't installed correctly.
1. Change your download threads to 1, and see if the problem persists. If it doesn't, then you were using too many simultaneous threads and Youtube throttled your IP.
2. If that doesn't work, see [Downloading Fails](#downloading-fails-repeatedly-attempts-to-download)

### GUI Bugs
Make sure your graphics drivers are updated. Restart yt-msd. If the issues persist, delete `gui-config.json` (WHILE YT-MSD IS CLOSED).

### Program throws error dialog boxes, but doesn't actually crash
Make an issue report, and tell me how you created the error. Since adding the error messages, I've been occasionally finding silent errors in certain places, that never crash the program or show up otherwise. Your only option is to not do whatever is causing the errors, and wait for me to fix the issue in a bugfix.

### Won't fetch a stream, won't play anything, very laggy
This is caused by windows audio drivers getting messed up. Check your audio device. If it's blank, then windows is trying to play audio on a device where the driver has crashed. You'll notice that other applications will act similar when playing sound. This is a problem with windows, because it doesn't have error handling if the audio pipeline fails. Unplug the problematic audio device and try again. If it still fails, your audio device is probably dying. (This happens to me occasionally when I use my half dead earbuds)

### Stream is fetched, and starts playing, but you can't hear anything
This seems to be caused by something else stealing your audio device and failing to give it back. It also could be a yt-msd bug, but I cannot consistently reproduce it. Stop anything else that is playing audio, then restart yt-msd. If it still doesn't work, make an issue.

### A video says "Search Failed. Check your connection or URL"
This is either two things:
1. Your internet temporarily dropped. Just try again and it will probably work.
2. The video is age restricted. Yt-msd is basically browsing YouTube as a guest, and just like a guest, it cannot fetch or play age restricted videos. Find a different video of the song that isn't age restricted.

### Search returns 0 results.
Your search terms are age restricted. Modify your search terms so that they aren't. This can also happen with bad search terms, or too many search terms.

### Search Failed. Check your connection or URL
If this is on a search, your internet temporarily dropped. Run the search again. If this is on a URL, check your URL by putting it into a browser. It's probably a 404 page. If this is on a playlist, your playlist is private, and yt-msd cannot see it. Playlists have to be either public or unlisted.

### Searches or stream fetches are slow
Your internet is slow, (are you downloading something?) or your computer lacks resources (Check your RAM and CPU utilization).

## Known Issues

Currently, there's nothing here. I've resolved anything that was previously listed in this category.
