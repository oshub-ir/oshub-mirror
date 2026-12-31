package com.oshub.mirror

/**
 * POSIX single-quote escaping for shell arguments passed to `/system/bin/sh -c` through
 * Shizuku's shell. Pure Kotlin (no Android dependencies) so it can be unit-tested on a JVM.
 *
 * Inside single quotes every character is literal; the only character that cannot appear is a
 * single quote itself, which is emitted as `'\''` (close quote, escaped literal quote, reopen).
 */
object ShellQuote {

    fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
}
