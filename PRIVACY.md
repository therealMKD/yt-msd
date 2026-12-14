# yt-msd Privacy Policy

| | |
| --- | --- |
| **Product** | yt-msd - a desktop program for downloading and managing music from YouTube |
| **Publisher** | therealMKD (https://github.com/therealMKD) |
| **This policy covers** | the Windows program (`therealMKD.yt-msd`, the `.exe` the installer puts in your `%LOCALAPPDATA%`), the yt-msd phone client for Android (`mkd.ytmsd.phone`), and the MusicBee plugin (`mb_YtMsd.dll`) - every version, the current release being 4.1 |
| **Policy version** | 1.0, last updated 12/13/2026 |
| **Written by** | therealmkd, **With AI Assistance** |
| **Questions** | https://github.com/therealMKD/yt-msd/issues |

## 1. Summary

- **There is no account.** yt-msd has no sign in features. It does not ask for any personal information in order to use it.
- **yt-msd has no server.** I do not collect any data from your computer. Yt-msd does not send any information outside of your computer, aside from yt-dlp requests and album art fetches. Everything else either stays on your PC, or stays on your local network in the case of sync.
- **Everything yt-msd creates stays on YOUR computer.** - your settings, your caches, your downloaded music, your sync records.
- **Every request yt-msd makes to the internet exists because you asked for something.** You type a search, it asks YouTube. You play a stream, it asks YouTube. You turn on "Fetch album art", it asks a public album-cover search. You leave update checks on, it asks GitHub whether a newer build exists. All of these requests can be turned off. [section 7](#7-the-controls-you-have).
- **Sync between yt-msd clients stays in your local network.** No outside access is initiated or allowed. Sync does not work outside your local network.
- **The program is open source** (Apache-2.0, https://github.com/therealMKD/yt-msd). You are welcome to question the privacy claims by looking at the code yourself.

## 2. What yt-msd is, and what this policy covers

yt-msd is a Windows program that searches YouTube, downloads the audio, tags it, normalizes the loudness, renames the files, plays them, and can keep copies of the same library in sync between a PC, an external drive, and an Android phone. It also ships a plugin that lets MusicBee open yt-msd's window.

This policy covers all three pieces of software published from this repository:

| Piece | What it is | Where it runs |
| --- | --- | --- |
| `yt-msd` for Windows | the main program | your Windows computer, as a per-user program. Sync can communicate with other yt-msd clients on your local network. |
| `mkd.ytmsd.phone` | the phone client: plays a synced chain, streams YouTube searches, pulls files over the LAN | your Android phone |
| `mb_YtMsd.dll` | the MusicBee plugin: opens yt-msd's window inside MusicBee and tells it to rescan when it closes | the same PC as MusicBee, no network of its own |

This policy does **not** cover YouTube itself, the yt-dlp and ffmpeg programs yt-msd runs for it, VLC Media Player, Windows' winget package manager, or your browser. Those have their own privacy policies, and [section 9](#9-third-parties-and-whose-policy-covers-what) gives details.

## 3. What yt-msd stores, and where it stores it

Nothing listed here leaves your machine unless you move it yourself.

### 3.1 On Windows - `gui_config.json`

One plain-text JSON file, written beside the program itself. A normal install puts the program in `%LOCALAPPDATA%\Programs\yt-msd`, so that is where the settings file lives. It is a plain file you can open in Notepad. It holds:

| What is in it | Details |
| --- | --- |
| Where your music goes | History of opened folders: Download path, local file browser paths. |
| What you downloaded before | the list of recently used playlists and video URLs, and the last search you typed |
| The session you left | **only if you tick "Restore Last Session on Startup"**: the search results that were on screen, which row was playing, the video id of a YouTube stream that was open, and where in a local folder you had stopped |
| How the program should look and behave | format, bitrate, volume, theme, accent color, window layout, thread counts, normalization and renaming choices |
| Commands you wrote | your custom yt-dlp arguments, your custom post-download script path, the renamer path - all of these are yours, typed by you, and never sent anywhere |
| Sync chains | for each chain you host or follow: its name, its folder, its 4-digit sync code, and the host IP and port a client chain was last reached at |
| Version Control | which version of yt-msd this copy has already told you about, and when yt-dlp was last checked for an update |

There is no name, no email, no address, no device identifier and no advertising identifier in this file. It contains paths on your own disk and the words you typed, and nothing else. Again, none of this information is ever sent outside of your local network.

### 3.2 On Windows - the other things on disk

| Where | What it is | When it exists |
| --- | --- | --- |
| `%USERPROFILE%\.yt-msd\artwork` | album cover images the program fetched, kept under the recording's own artist and title so it never asks the web twice for the same cover | only while "Fetch album art" is on |
| your download folders | the music files themselves, with the tags written into them | wherever you pointed the program |
| beside the program, `yt-msd-crash.log` | brief error codes to help you figure out why yt-msd crashed if it did crash. **I do not get this data unless you give it to me in an issue report!** | only when something went wrong |
| `phone-copies` beside the program | the chain copies a phone client asked this PC to hold | only while you host chains a phone follows |

The program can also print, **on the console only and only when you start it with `--trace`**, the exact yt-dlp / ffmpeg / winget command lines it is running, so a bug report can quote them. It never writes those lines to a file.

### 3.3 On the phone

The Android client keeps everything in its own private app storage, which Android hides from other apps and wipes when you uninstall:

- its list of chains: the chain's name, its 4-digit sync code, and the host PC's IP and port;
- the audio files it pulled from a chain, under its own `files/yt-msd/chains/` folder;
- a cover-art cache;
- the state it puts back when the window is rebuilt or reopened: which page you were on, which row the play bar is standing on, shuffle, stop-after, and the words you had typed into its YouTube search;
- the current search's play order. **Those search words stay on the phone; the phone does not send them to the PC, or anywhere else.**

The phone asks Android for: `INTERNET` and network state (to reach the PC and YouTube), a wake lock and a media-playback foreground service (so the sound survives the window going away), the notification permission (for the playback notification, asked for only when you enable it), and `BLUETOOTH_CONNECT` (for "Play when the car connects", asked for only when you flip that switch - it only listens for a paired device connecting, never reads contacts, never scans, and never asks for location).

### 3.4 What it changes outside its own files

- **Windows Firewall:** when you open the sync window, Windows may ask you to allow yt-msd to be reached on your network. That prompt is Windows'; the program only binds its sync ports and asks.
- **Startup:** if you tick "Run yt-msd on Windows Startup", the program writes one value under `HKCU\Software\Microsoft\Windows\CurrentVersion\Run` naming its own exe. Unticking the box deletes it. Nothing else is written to the registry beyond the standard uninstall entry the installer makes.
- **yt-dlp:** on a first run the program can run `winget install yt-dlp.yt-dlp` so it has something to search and download with. That is Microsoft's package manager doing an install you can decline; you can install yt-dlp yourself instead. Note: many features of the program will not work if you do not have yt-dlp installed.
- **Export:** the **Export...** button on the Settings page writes a `.zip` to a place you choose - your settings, optionally the sync chains, optionally copies of the music folders you tick. All configuration is done by the user, manually. **Import...** is the same in reverse and replaces this machine's settings outright.

## 4. Every network request yt-msd makes

### 4.1 Out to the internet

These are the only addresses the program pings. There is no other outbound traffic.

| Service | What goes out | When it happens | How to stop it |
| --- | --- | --- | --- |
| **YouTube** - `youtube.com`, and the `googlevideo.com` hosts yt-dlp picks. On the PC this is done by the yt-dlp installed on your system; the phone carries its own copy | the search words you typed, and the video or playlist URL you entered, with a plain browser-style User-Agent. Nothing that identifies you: no account, no cookie, no device id | every search, every playlist read, every stream played, every download | don't search or download; the program asks nothing of YouTube on its own |
| **`i.ytimg.com`** - YouTube's thumbnail host | one video id, for the thumbnail of that one video | only while a YouTube search result list or a stream's artwork is on screen | not separately switchable; it asks nothing of a search you did not start |
| **`itunes.apple.com`** and **`api.deezer.com`** on the PC; the same two plus **`musicbrainz.org`** and **`coverartarchive.org`** on the phone | the artist and title text taken from the file's name or its existing tags - the same two words you would type into a web search for that album | only while "Fetch album art" is on, and only for a recording it has no picture of already | untick "Fetch album art" |
| **`api.github.com`** | a URL naming the repository whose release is wanted, and a User-Agent that says `yt-msd-updater`. It contains nothing about you or your library; GitHub logs your IP address the way any web server would | once per start, asking whether a newer yt-msd exists; and at most once a week, asking whether a newer yt-dlp exists | tick "Never notify me again about updates" when the update box appears, and "Never notify me about yt-dlp updates" in Settings |
| **`github.com`** (release downloads) | the same as any browser download, when you say yes to an update | only if you choose to install an update | install updates yourself from the releases page |
| **winget** (Microsoft) | whatever winget itself sends to Microsoft when it installs or updates yt-dlp | only if you let the program install or update yt-dlp | install yt-dlp yourself, or run winget yourself |

### 4.2 Across your own local network (sync)

Sync is the one part of yt-msd that talks to other machines, and by design it can only talk to machines on the same local network as you.

- **Discovery - UDP, port 63350.** While this machine hosts at least one chain it broadcasts, to the local network only, a short note: the sync codes it hosts, the chain names, its own IP address and the TCP port it is listening on. A machine looking for a host broadcasts a question and gets the same fields back. Nothing is sent to the internet, and nothing is sent to a router or a relay - there is no relay, no account, no hole-punching, and yt-msd never touches your router's settings.
- **Transferring - TCP, the first free port in 63350-63370.** A sync session carries: the 4-digit sync code, the chain's name, the list of files on each side with their sizes, modification times and SHA-256 checksums, the delete / keep / restore decisions a person is asked to make, and the audio file bytes themselves. If you choose to pull a host's settings onto a client, that settings file travels over the same link - and the parts of it that describe a specific machine (that machine's chains, folders and scripts) are deliberately dropped when it arrives.
- **This traffic is not encrypted.** There is no server in the middle to hold a certificate and no cloud service to authenticate against; the link exists only between two machines standing in the same room. That means: anyone else on that same network can see that traffic and what is in it, and a machine on the network can offer your sync code - 4 digits is a pairing convenience, not a lock. **So: host a chain on a network you trust, and do not host one on an unsecure network.** Turn on guest-network / client isolation on your router if you want the two separated, or simply do not create a chain: with no chain there is no listener, no broadcast and nothing to reach.

### 4.3 The programs yt-msd runs for you

yt-msd does not contain a YouTube downloader of its own. It drives other programs, and hands each of them exactly what the job needs: the search words, the URL, the file path. **yt-dlp** does the searching and downloading, and is the one program that has to be installed apart from yt-msd - by winget on a first run, as [section 3.4](#34-what-it-changes-outside-its-own-files) says, or by you. **ffmpeg and ffprobe** do the loudness measurement, the silence trimming and the transcoding, and those two come inside the yt-msd installer and are run from the program's own folder; yt-msd never downloads them, and does not look for a copy installed somewhere else first. **VLC** does the playback and is installed separately by you. yt-msd does not pass any of them your settings file, your sync chains or anything else about you. What those programs send over the network themselves, and how they handle it, is governed by their own policies.

## 5. Credentials, cookies, and accounts

- **No accounts.** yt-msd has no sign-in. It will never ask you to sign in.
- **No credentials are stored.** There are no credentials associated with yt-msd.
- **No cookies, and your browser is not touched.** yt-msd never reads cookies out of Chrome, Edge, Firefox or anything else. Neither client loads a cookie file: the phone's YouTube engine explicitly loads none. So every request the program makes to YouTube is the anonymous, logged-out request any browser makes when you search without signing in, and YouTube's own privacy policy covers what YouTube does with that request.
- **yt-msd sets no cookies of its own** and keeps no session with any service.
- **The one door you have to open yourself.** The Settings page has a "Custom yt-dlp arguments" box, and yt-dlp has its own `--cookies` / `--cookies-from-browser` options for people who want to download from a private or age-gated YouTube account. These are manually edited options, yt-msd never edits them and will not edit them.
- **Bluetooth.** "Play when the car connects" reads which of your own paired devices just connected, on the phone, locally. That information is not stored, not sent to the PC, and not sent anywhere else.

## 6. Retention and deletion

Nothing yt-msd stores is stored "for a period". That means: **when you delete it, it is gone for good.** Yt-msd stores NO TELEMETRY. Your data is completely gone if and when you remove it from your pc.

| What | Where it lives | How to delete it |
| --- | --- | --- |
| Your settings, folders, recent playlists, last search, saved session, sync chain definitions | `gui_config.json`, beside the program - normally `%LOCALAPPDATA%\Programs\yt-msd\gui_config.json` | Settings → **Reset to Default Config** (this deletes the file and starts a new one), or close yt-msd and delete the file. Uninstalling does **not** delete it, deliberately, so an update or a reinstall keeps your library pointed at the right folders - so delete it yourself if you want it gone |
| Saved session (the last search's results, the row that was playing) | inside `gui_config.json` | Disable **"Restore Last Session on Startup"** and restart: the saved session is not put back and is not written again |
| Album cover cache | `%USERPROFILE%\.yt-msd\artwork` | delete the folder. It refills only if you leave "Fetch album art" on |
| The music you downloaded | wherever you pointed the program | Delete it like any other file |
| Sync records | each synced folder carries a small sidecar text file naming the chain it belongs to and its sync code; the chain definitions live in `gui_config.json` | delete the chain in the sync window (that stops the link and stops both machines broadcasting or listening for it), then delete the folder's sidecar file and the files themselves |
| Crash log | `yt-msd-crash.log`, beside the program | delete the file. It is only ever written when something already went wrong, and it never leaves the machine |
| Everything the phone holds | the app's private storage: chains, pulled files, cover cache, saved state | Android → Settings → Apps → yt-msd → **Clear data**, or just uninstall - Android removes the app's storage |

## 7. The controls you have

- **"Restore Last Session on Startup"** - off by default. Turn it off and the program keeps no record of what you were last listening to or searching for.
- **"Fetch album art for files that have none"** - off, and the program never asks Apple or Deezer for a cover (and on the phone, never MusicBrainz or the Cover Art Archive either).
- **"Never notify me again about updates"** (in the update box) and **"Never notify me about yt-dlp updates"** (in Settings) - both on, and the program makes no `api.github.com` call at all. They are also the `disable_update_checks` and `disable_ytdlp_updates` values in `gui_config.json`, so you can set them in the file.
- **No chain, no listener.** Don't create a sync chain and yt-msd binds no port, broadcasts nothing and answers nothing. Delete a chain and that stops immediately.
- **"Run yt-msd on Windows Startup"** - Off by default. Disabling it removes the startup entry.
- **"Custom yt-dlp arguments"** - you can point yt-dlp at a proxy, a different user-agent, or an account cookie file. What you type there is executed for you and only for you.
- **Reset to Default Config** on the Settings page wipes the settings file completely.

## 8. What yt-msd never does

All of these statements can be verified by reading the code yourself. Building an exe from the source with the build scripts will create an IDENTICAL file as is included in releases.

it does not collect telemetry or usage statistics; it does not phone home about anything other than the version numbers in [section 4.1](#41-out-to-the-internet); it does not upload crash reports; it contains no analytics SDK, no advertising SDK, no attribution SDK and no third-party tracking pixel; it does not sell, rent, share or broker any data, because it holds none to sell; it does not collect your name, email, phone number, contacts, location, photos, camera, microphone, clipboard or browsing history; it does not keylog; it does not run a background service, a driver or anything at elevated privilege; and it does not mine cryptocurrency or run code that was not in the release you downloaded.

## 9. Third parties, and whose policy covers what

| Party | What yt-msd sends it | Whose policy covers the rest |
| --- | --- | --- |
| YouTube / Google | your search words, the URLs you enter, the video ids it needs to serve the audio and the thumbnails, your IP address | YouTube's Terms of Service and Google's Privacy Policy. You are using YouTube with a different piece of software, not with YouTube's own app or website, so it is worth reading them; nothing you download is yours to redistribute unless you have the rights to it |
| Apple (iTunes Search) and Deezer, plus MusicBrainz and the Cover Art Archive on the phone | artist and title text for a recording it needs a picture of, one lookup each, cached so it is not asked twice | each service's own policy. These are public, key-free search endpoints, and the program names itself in the User-Agent each one asks for |
| GitHub | the version check described in [section 4.1](#41-out-to-the-internet), and the update download if you take one | GitHub's Privacy Statement |
| Microsoft (winget, Windows) | whatever winget and Windows send when they install or update yt-dlp, show a firewall prompt, or run the program | Microsoft's Privacy Statement |
| yt-dlp (installed with winget), ffmpeg and ffprobe (shipped inside the yt-msd installer), VLC (installed separately) | the search words, the URL, the file paths - nothing else | those programs' own policies and documentation |

## 10. Children

yt-msd is a music-library utility and is not directed at children. It has no age gate and no accounts. It fetches material that is publicly available on YouTube, and YouTube's own terms set the rules about who may use YouTube and what may be watched and downloaded; a parent or guardian should decide what a child uses this program for, the same way they would for any downloader.

## 11. Security

- **Installed per-user, run per-user.** The installer needs no administrator rights, installs into your own profile (`%LOCALAPPDATA%\Programs\yt-msd`), and every file it writes is written under your own account with your own permissions. There is no Windows service, no driver, no startup requirement, and no elevated helper.
- **Updates arrive over HTTPS from GitHub**, and when you install with winget, winget checks the download against the SHA-256 hash written in the package manifest before running it.
- **Nothing secret travels.** No credentials exist to be intercepted, and no cookie ever crosses a wire.
- **The local-network link is plaintext**, as [section 4.2](#42-across-your-own-local-network-sync) says plainly, because there is no service in the middle to authenticate to. It is reachable from your own local network only, it is off unless you create a chain.

## 12. Your privacy rights

Because yt-msd sends nothing to its author and has no server, there is no personal data of yours held by the author of yt-msd. In the language of the GDPR and similar laws, there is no controller role for us to fulfil, no data to give a copy of, correct, export, or erase, and no objection to process.

What is in your hands is the data on your own machine, and [sections 6](#6-retention-and-deletion) and [7](#7-the-controls-you-have) tell you how to see it, cut it back, and delete it; and the requests listed in [section 4](#4-every-network-request-yt-msd-makes) go to the services named there, whose own privacy policies and rights procedures apply to what those services do with them. Under the CCPA/CPRA and similar laws: yt-msd does not "sell" or "share" personal information, and does not display behavioral advertising.

## 13. Changes to this policy

The version and effective date sit at the top of this page. Every version of it is in the repository's history, so what the policy said about a given release can be looked up after the fact rather than being asserted. yt-msd will not interrupt you to announce a change to this page - it does not contact the author for anything, so this page and the release notes are how you find out.

## 14. Contact

Open an issue: **https://github.com/therealMKD/yt-msd/issues**

That is the one inbox, used for bugs, features and privacy questions alike. If you want a privacy matter kept out of the open, use a private security advisory on the same repository (Security → Report a vulnerability) and it reaches the same one person without being published.

---

*yt-msd is distributed under the Apache License, Version 2.0, without warranty. This page describes what the software does; it is not a contract and it does not change the license.*
