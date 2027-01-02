# Open Source Software under the Apache License, Version 2.0
# Part of the yt-msd GUI package (yt_msd.playback.stream).

# Keeping one track playing. A YouTube stream URL is a signed link with a lifetime rather than a file:
# partway through a long track - or after a track has been paused for an hour - it stops answering, and
# libVLC reports that as nothing useful.
STREAM_STALL_SECONDS = 8

STREAM_RESUME_GRACE = 20          # seconds a track the listener had stopped gets, once playing again, before a still position counts as a stall

STREAM_URL_MAX_AGE = 30 * 60      # seconds the URL on the player may be before a scrub or Play re-resolves it

STREAM_REFETCH_LIMIT = 3          # self-healing re-resolutions per track before the player says so and waits

STREAM_RENEW_COOLDOWN = 10        # seconds between two re-resolutions of the same track

STREAM_RENEW_OK_MS = 30000        # milliseconds of a track a re-resolved stream must carry past the reload point before its allowance of self-healing tries is handed back

STREAM_END_SLACK_MS = 15000       # a stream that ended this far short of its length did not finish

STREAM_SEEK_RESTORE_TIMEOUT = 12  # seconds a scrub or a restored position stays queued for fresh media

STREAM_ADVANCE_SKIP_LIMIT = 3     # automatic changeovers to try past rows that have no stream before the player stops trying

# STREAM_OPEN_TIMEOUT is the backstop behind the retries below, and the shape they cannot answer: media
# that never falls over at all.
STREAM_OPEN_TIMEOUT = 25          # seconds handed-over stream media gets to report its first position

# The retry inside that window is the part the measurement actually bought, so it has the two numbers it
# was measured with. What fails is the FIRST open of a freshly minted link: the link answers the app's
# own preflight, and the player is refused it.
STREAM_OPEN_RETRY_AFTER = 1.5     # seconds after a hand-off before a media that never opened is handed back to the player
STREAM_OPEN_RETRIES = 2           # times the same link is put in front of the player again before anything is re-resolved
# ...and the same moment again past the LAST of those tries is the fast end of the whole business: a
# media that has fallen over after every free try is convicted then - about 4.5 s after the hand-off -
# rather than sitting silent until STREAM_OPEN_TIMEOUT, because that timeout exists for a media that is
# still Opening, and a media that has already reported Ended or Error a second time is not waiting on
# anything.

# STREAM_CARRIED_MS is how much of a track counts as having actually been heard - as opposed to the
# player having briefly reported a position on it.
STREAM_CARRIED_MS = 2000          # milliseconds of a track the player must report before it counts as carried
