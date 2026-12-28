# Open Source Software under the Apache License, Version 2.0
# Part of the yt-msd GUI package (yt_msd.playback.prefetch).

# Playback reads ahead of the player. A stream URL takes a handful of seconds to resolve with yt-dlp -
# measured on 11 Dec 2026 at 5.0-5.3 s over IPv4 and 5.9-6.3 s without it, and re-measured on
# 28 Dec 2026 at 2.4-5.1 s now that the ask goes to a quicker player (STREAM_PLAYER_CLIENTS in
# yt_msd.ytdlp.runner) - and that time used to land between two tracks: the player sat on an empty
# media while the successor's URL was fetched, which looked like a skip or a laggy start. So the
# successor is resolved while the current track still has this many seconds left, on its own thread,
# and the resolved URL is held ready.
# PREFETCH_URL_MAX_AGE is the guard: a YouTube stream URL that has been sitting
# longer than that has expired and is resolved again.
PREFETCH_SECONDS_BEFORE_END = 30

PREFETCH_URL_MAX_AGE = 15 * 60  # seconds a prefetched stream URL is still trusted

PREFETCH_CACHE_LIMIT = 4        # resolved stream URLs held at most

# The same trick, moved from between tracks to in front of a click. A track whose URL is already
# resolved starts in the time it takes libVLC to open it; a track nobody read ahead for starts after the
# whole yt-dlp ask - and the listener noticed exactly that difference, saying the read-ahead tracks
# "always work quickly" and a first click does not. So the first rows of a search that has just landed
# are resolved as it lands, before anybody has decided which row they are going to click. The cost is
# one yt-dlp run per row warmed, and a warmed URL that is never clicked is thrown away; the wait it
# removes is the one every listener pays every time they run a search.
PREFETCH_WARM_ROWS = 2

# How long a click on a row whose URL is still being resolved waits for the read-ahead that is already
# running rather than starting a second ask of its own. The ask is 5-6 s, so the wait is that ask and no
# more - and it is shorter than starting a fresh one, because the run it is waiting on started seconds
# ago. Outlast it and the click resolves the track the ordinary way, so the worst case here is the same
# yt-dlp run the click would always have made.
PREFETCH_JOIN_WAIT = 25
