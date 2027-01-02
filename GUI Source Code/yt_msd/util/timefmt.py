# Open Source Software under the Apache License, Version 2.0
# Part of the yt-msd GUI package (yt_msd.util.timefmt).

# The pane is handed the height the finished folder is going to occupy as soon as its listing is known,
# and it keeps that height until the fill is done.


def _format_audio_duration(seconds):
    """The duration text a local row shows: H:MM:SS at an hour or more, M:SS under it."""
    try:
        d = float(seconds)
    except (TypeError, ValueError):
        return ""
    if d <= 0:
        return ""
    if d >= 3600:
        return f"{int(d // 3600)}:{int((d % 3600) // 60):02d}:{int(d % 60):02d}"
    return f"{int(d // 60)}:{int(d % 60):02d}"
