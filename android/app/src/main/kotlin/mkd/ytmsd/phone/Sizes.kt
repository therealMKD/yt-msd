// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The size of a file, in the words a person reading a list of them can use.
package mkd.ytmsd.phone

import java.util.Locale

object FileSize {

    /** Bytes, in the words a row shows. `2.8 MB`, `684 KB`, `512 bytes`. */
    fun words(bytes: Long): String = when {
        bytes >= GIGABYTE -> String.format(Locale.US, "%.2f GB", bytes.toDouble() / GIGABYTE)
        bytes >= MEGABYTE -> String.format(Locale.US, "%.1f MB", bytes.toDouble() / MEGABYTE)
        bytes >= KILOBYTE -> "${bytes / KILOBYTE} KB"
        else -> "$bytes bytes"
    }

    /** Is a file that was asked for as a small copy as big as the file it was made from? */
    fun isFullCopyOf(askedAsSmallCopy: Boolean, heldBytes: Long, hostBytes: Long): Boolean =
        askedAsSmallCopy && hostBytes > 0L && heldBytes >= hostBytes

    private const val KILOBYTE = 1000L
    private const val MEGABYTE = 1000L * 1000L
    private const val GIGABYTE = 1000L * 1000L * 1000L
}

/**
 * A length of time in the words the desktop's bar writes (`util/timefmt.py`): `0:47`, `3:52`,
 * `1:02:05`.
 * A file's length on the right end of a row is a number a person reads at a glance, and `232000 ms` is
 * not a number anyone reads.
 */
object Clock {

    /** Milliseconds as `m:ss`, with the hours when there are hours. Empty for no length at all. */
    fun words(millis: Long): String {
        if (millis <= 0L) return ""
        val seconds = (millis / 1000L).toInt()
        val hours = seconds / 3600
        val minutes = (seconds % 3600) / 60
        val rest = seconds % 60
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, rest)
        } else {
            String.format(Locale.US, "%d:%02d", minutes, rest)
        }
    }
}
