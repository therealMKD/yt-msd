# Open Source Software under the Apache License, Version 2.0
# Part of the yt-msd GUI package (yt_msd.playback.stream).

# Keeping one track playing. A YouTube stream URL is a signed link with a lifetime rather
# than a file: partway through a long track - or after a track has been paused for an hour -
# it stops answering, and libVLC reports that as nothing useful. The media on the player
# either falls to vlc.State.Error or goes on claiming Playing with a position that has
# stopped moving, and in both cases scrubbing does nothing and Play does nothing, so the only
# way back was to pick the track again. Two rules sit in front of every re-resolution the app
# starts by itself. The first is the opposite one: a stream that is measurably answering is left
# alone, which _stream_is_playing_now() is the question of (see _stream_needs_renew). The second is
# the hard gate, and it is the player's own report rather than any inference of this app's: while
# libVLC says the media on the player is Playing, nothing here re-fetches that track. The reason is
# that a position which has stopped moving is the only evidence there is, and it is not evidence
# that tells a stopped stream apart from one refilling its buffer, or one whose reported position
# has fallen behind the audio still on its way out of VLC - and the listener is hearing the last two
# while a fetch replaces the media under them. So a still position is noticed, said out loud, and
# left alone: the listener's own Play press or scrub goes through the same verdict this watchdog
# just made and re-resolves that same track, at that same position, in the same second. Only a
# stream that reports its own failure reloads itself - vlc.State.Error, or an ending well short of
# the track's own length (see _stream_ended_short) - keeping its position, up to
# STREAM_REFETCH_LIMIT times per track. STREAM_STALL_SECONDS is how long a reported position may
# stand still while the player claims Playing before this app calls that stream dead enough to say
# so; it no longer decides whether to fetch anything, because nothing fetches behind the player's
# back. It is a rule about a position that STOPPED moving, so it asks whether this media ever handed
# out time at all first: a zero that never changed is not a stream that froze, it is a stream that
# never opened, and that fault belongs to the retry below - the one that knows the free fix. Convicting
# it here is what left a listener with a track stopped at 0:00 and a Play button that re-mints the very
# link that would have opened. STREAM_RESUME_GRACE is how
# long a track the listener had stopped gets once it is playing again - a paused stream has to
# reconnect before it reports a moving position, so the first still position after a resume is not
# the evidence a still position is in a track that has been running the whole time. Neither clock
# runs at all while the listener has the track stopped (see _watch_stream_liveness), which is what
# used to reload a paused track for nothing: pause one for longer than STREAM_STALL_SECONDS and the
# first tick after Play convicted it on the position it had left behind before the pause.
# STREAM_URL_MAX_AGE is the backstop: a loaded URL
# that old is re-resolved the moment the user scrubs or presses Play, unless the player is
# measurably advancing on it - a stream that is working is left alone however old its URL is,
# and so is a stream that was only ever loaded and left sitting, which is the track the session
# restore preloads at start up. Age alone reloads a stream that has actually been heard and has
# then gone idle; reloading anything else is a restart rather than a recovery, and the two are
# told apart by _stream_listened.
# STREAM_END_SLACK_MS is how far short of its own reported length a media may "end" before
# that ending is read as a stream that gave up rather than a track that finished.
# STREAM_RENEW_OK_MS is what a re-resolved stream has to be worth before the allowance of
# self-healing tries is handed back to it: a reload that only produced media which died again
# has bought nothing, and counting it as a fresh allowance is what let one unplayable track
# re-fetch itself forever - yt-dlp answered every ask, so the limit was never reached.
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
# that never falls over at all. Every other rule in this
# file is careful not to judge a stream for taking its time - Opening and Buffering are states the
# watchdog arms a clock on and then leaves alone, because a stream that is slow to open is not a
# stream that has given up. That is correct right up until the media was never going to open at all:
# it sits in Opening, reports nothing, plays nothing, and is never asked about again. Measured on this
# machine on 11 Dec 2026, on two rows, the first media a freshly resolved stream link is turned into
# ended inside a second without ever leaving NothingSpecial on four of six tries, while the same link
# handed to the player a moment later was already advancing inside two seconds - which is
# what the listener describes as a track that "will not play, it just re-fetches", and what they fix
# themselves by pressing the track again. So media that has never reported a position at all gets this
# long to report one, counted from the moment it was handed over; after that it is called what it is -
# a stream that failed to open - and gets the same recovery a vlc.State.Error gets. Media that has
# handed out a position above zero is exempt, and so is a resumed track, because that first position is
# the whole of what tells a late opening apart from a dead one. A position of exactly zero settles
# nothing: measured the same evening, libVLC holds a stream at position 0, reporting Playing with its
# length known, for one and a half to nearly three seconds - whether it is about to carry the music or
# about to fall over to Ended because the link refused it. So the exemption waits for a number above
# zero, and the state that reports it matters only along with the position it reports with it: media is
# handed back or convicted out of Ended, Error, Stopped and NothingSpecial, or out of Playing while its
# position is still zero - a silent Playing is a track making no sound, which is the fault this is for -
# and never out of Playing with a position under it, nor out of Opening or Buffering.
STREAM_OPEN_TIMEOUT = 25          # seconds handed-over stream media gets to report its first position

# The retry inside that window is the part the measurement actually bought, so it has the two numbers
# it was measured with. What fails is the FIRST open of a freshly minted link: the link answers the
# app's own preflight, and the player is refused it. Measured on 11 Dec 2026 across two rows and six
# freshly resolved links, the first attempt libVLC made at a link opened nothing 4 times out of 6;
# the same link handed over again 1.5 seconds later opened every one of 6 times, and the same link
# handed over again immediately - or after a request of our own to the playlist first, which is what
# the preflight already is - opened nothing either. So what the link wants is the moment, not another
# request, and the moment is free: nothing waits on it unless the first open failed, which is the case
# that was silent before. Two goes because two goes is what the same link needed on the row where one
# was not enough, and because a link that is genuinely no good still runs out into the timeout above
# and is re-resolved like any other dead stream. Each go is held a multiple of the moment - 1.5 s and
# 3.0 s past the hand-off - and additionally a whole moment past the hand-back before it, because a
# hand-back starts an open of its own whose first reported state is the very NothingSpecial this verdict
# reads as a refusal: measured on 11 Dec 2026, spacing only off the hand-off had the second retry cancel
# the open the first one had started, which is a stream that has just begun playing being stopped and
# restarted. The clock the whole business ends on is still the hand-off's own and never re-started, so
# the timeout above is still the last word.
STREAM_OPEN_RETRY_AFTER = 1.5     # seconds after a hand-off before a media that never opened is handed back to the player
STREAM_OPEN_RETRIES = 2           # times the same link is put in front of the player again before anything is re-resolved
# ...and the same moment again past the LAST of those tries is the fast end of the whole business: a media that has
# fallen over after every free try is convicted then - about 4.5 s after the hand-off - rather than sitting silent until
# STREAM_OPEN_TIMEOUT, because that timeout exists for a media that is still Opening, and a media that has already
# reported Ended or Error a second time is not waiting on anything. Reported on 11 Dec 2026, "it plays, but it sits
# there and then refetches": the refetch was right and the wait in front of it was not.

# STREAM_CARRIED_MS is how much of a track counts as having actually been heard - as opposed to the player having
# briefly reported a position on it. "Never handed out time" was the line between a refused open and a stream that had
# been listened to, and reported on 11 Dec 2026 it is too bright a line: a link that is refused can hand out a few
# hundred milliseconds - enough to look, to every rule in this block, like a stream the listener was hearing - and then
# fall over inside the first second. That fault was being answered with a re-resolution, which is the expensive answer:
# measured the same day on this machine one stream ask costs 5.0 s to 6.3 s, so the listener sat in silence for five
# seconds while a second try at the link already on the player - which is the thing measured to fix a refused link, 6
# of 6 - was never even asked. A media under this line has therefore not been carried: it belongs to the same-link
# retry, and its allowance of re-resolutions stays whole. Over it, the listener had music in his ears and the
# allowance is exactly what it is for. Two seconds is the longest silence libVLC was measured holding a stream it had
# opened at position 0 - one and a half to nearly three - which is also what a real stream spends crossing the bottom
# of a track, so the line sits where a genuine stream is already safely over it.
#
# The line is not the whole answer, and the same evening's next report said so: "sometimes it will START PLAYING and
# still refetch - you hear half a second of music, then a pause, and then it starts over again." Half a second of
# music is under this line, so that media was being handed the same link back over the top of itself, which stops a
# stream that had begun. The player's own word settles it alongside the number: a media it ever reported Playing WITH a
# position under it had audio coming out of it, and is carried at once however little of the track it had reached. A
# position handed out while the player never said Playing - the shape a refused link makes on its way to Ended - still
# is not carried, and that is the case the free try exists for.
STREAM_CARRIED_MS = 2000          # milliseconds of a track the player must report before it counts as carried


