# Open Source Software under the Apache License, Version 2.0
# Part of the yt-msd GUI package (yt_msd.playback.prefetch).

# Playback reads ahead of the player.
PREFETCH_SECONDS_BEFORE_END = 30

PREFETCH_URL_MAX_AGE = 15 * 60  # seconds a prefetched stream URL is still trusted

PREFETCH_CACHE_LIMIT = 4        # resolved stream URLs held at most

# The same trick, moved from between tracks to in front of a click.
PREFETCH_WARM_ROWS = 2

# How long a click on a row whose URL is still being resolved waits for the read-ahead that is already
# running rather than starting a second ask of its own. The ask is 5-6 s, so the wait is that ask and no
# more - and it is shorter than starting a fresh one, because the run it is waiting on started seconds
# ago.
PREFETCH_JOIN_WAIT = 25
