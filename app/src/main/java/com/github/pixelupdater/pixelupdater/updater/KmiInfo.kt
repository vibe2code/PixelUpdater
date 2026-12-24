/*
 * SPDX-FileCopyrightText: 2026 Pixel Updater contributors
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.github.pixelupdater.pixelupdater.updater

import android.system.Os
import android.util.Log
import java.io.File

/**
 * A parsed Android GKI kernel version string and its KMI (Kernel Module
 * Interface) identity.
 *
 * Two very different shapes flow through here:
 *
 *  * a `uname -r` style release, e.g. `6.12.93-android16-6-g09e1901ee09d-ab...`,
 *    where `6.12.93` is the kernel version and the number right after
 *    `android16-` is the *KMI generation* (`6`); and
 *  * an ACK branch reference, e.g. `android16-6.12`, where the number after
 *    `android16-` is a dotted *kernel series* (`6.12`), not a generation.
 *
 * The parser tells the two apart by whether the token after `android<rel>-`
 * is dotted. Everything is nullable because any one field may be missing from
 * a given string (a bare tag like `heybooboo-6.12.93-g...` carries no android
 * release at all).
 */
data class KmiInfo(
    /** The exact string this was parsed from, for logging and display. */
    val raw: String,
    val major: Int? = null,
    val minor: Int? = null,
    val patch: Int? = null,
    /** The Android platform release the KMI belongs to, e.g. `16`. */
    val androidRelease: Int? = null,
    /** The KMI generation counter, e.g. `6` in `android16-6`. */
    val kmiGeneration: Int? = null,
) {
    /** Kernel series `major.minor`, e.g. `6.12`. */
    val kernelSeries: String?
        get() = if (major != null && minor != null) "$major.$minor" else null

    /** Full kernel version `major.minor.patch`, e.g. `6.12.93`. */
    val kernelVersion: String?
        get() = when {
            major == null || minor == null -> null
            patch == null -> "$major.$minor"
            else -> "$major.$minor.$patch"
        }

    /** Short KMI tag, e.g. `android16-6`. */
    val kmi: String?
        get() = if (androidRelease != null && kmiGeneration != null) {
            "android$androidRelease-$kmiGeneration"
        } else {
            null
        }

    /**
     * Canonical, fully-qualified KMI key, e.g. `6.12-android16-6`.
     *
     * This is the identity that actually decides module/ABI compatibility: a
     * module built against it loads on any `6.12.y-android16-6` kernel
     * regardless of the sublevel `y`.
     */
    val kmiKey: String?
        get() {
            val series = kernelSeries ?: return null
            val tag = kmi ?: return null
            return "$series-$tag"
        }

    /** Something human-readable even when the KMI could not be fully resolved. */
    val display: String
        get() = kmiKey ?: kernelVersion ?: kmi ?: raw

    /**
     * Whether a kernel with [this] KMI is interchangeable with [other].
     *
     * Requires the kernel series, Android release and KMI generation to all be
     * known on both sides and to match. An unknown field means "cannot
     * confirm", which callers must treat as *not* a confident match.
     */
    fun isCompatibleWith(other: KmiInfo): Boolean {
        val a = kmiKey ?: return false
        val b = other.kmiKey ?: return false
        return a == b
    }

    /**
     * Looser "same KMI line" test used for the kernel-update track, where the
     * generation is often not advertised in a release's metadata. Matches on
     * Android release (when both are known) plus kernel series.
     */
    fun sameKmiLine(other: KmiInfo): Boolean {
        val aSeries = kernelSeries ?: return false
        val bSeries = other.kernelSeries ?: return false
        if (aSeries != bSeries) {
            return false
        }
        // If both sides state an Android release, it must agree. If one side
        // doesn't state it (e.g. a bare tag), fall back to series-only.
        if (androidRelease != null && other.androidRelease != null &&
            androidRelease != other.androidRelease) {
            return false
        }
        return true
    }

    companion object {
        private val TAG = KmiInfo::class.java.simpleName

        private val THREE_PART = Regex("""(\d+)\.(\d+)\.(\d+)""")
        private val TWO_PART = Regex("""(\d+)\.(\d+)""")
        // Captures the android release, the token after the dash, and whether
        // that token is dotted (a kernel series rather than a generation).
        private val ANDROID = Regex("""android(\d+)-(\d+)(\.\d+)?""")

        /**
         * Parse any kernel version / KMI string. Never throws; unparseable
         * input yields a [KmiInfo] with only [raw] set.
         */
        fun parse(raw: String): KmiInfo {
            val s = raw.trim()

            var major: Int? = null
            var minor: Int? = null
            var patch: Int? = null

            // A full major.minor.patch (uname / tag form) wins.
            val three = THREE_PART.find(s)
            if (three != null) {
                major = three.groupValues[1].toIntOrNull()
                minor = three.groupValues[2].toIntOrNull()
                patch = three.groupValues[3].toIntOrNull()
            }

            var androidRelease: Int? = null
            var generation: Int? = null

            val android = ANDROID.find(s)
            if (android != null) {
                androidRelease = android.groupValues[1].toIntOrNull()
                val afterDash = android.groupValues[2]
                val dotted = android.groupValues[3]
                if (dotted.isEmpty()) {
                    // `android16-6` -> generation 6
                    generation = afterDash.toIntOrNull()
                } else if (major == null) {
                    // `android16-6.12` -> kernel series 6.12, no three-part found
                    major = afterDash.toIntOrNull()
                    minor = dotted.removePrefix(".").toIntOrNull()
                }
            }

            // Last resort: a bare two-part series with no three-part match.
            if (major == null) {
                val two = TWO_PART.find(s)
                if (two != null) {
                    major = two.groupValues[1].toIntOrNull()
                    minor = two.groupValues[2].toIntOrNull()
                }
            }

            return KmiInfo(
                raw = s,
                major = major,
                minor = minor,
                patch = patch,
                androidRelease = androidRelease,
                kmiGeneration = generation,
            )
        }

        /**
         * The KMI of the kernel this process is running on. Needs no root.
         *
         * Reads `/proc/version`, NOT `Os.uname()`: on the rooted KernelSU
         * devices this app targets, SUSFS spoofs the `uname` syscall to report
         * the stock kernel (to pass integrity checks), so `uname` would report
         * the wrong — stock — kernel and the OTA guard would compare the incoming
         * kernel against it instead of the real custom one. `/proc/version` is
         * world-readable and is not spoofed by SUSFS. Falls back to `uname` only
         * if `/proc/version` can't be read or parsed.
         */
        fun current(): KmiInfo? {
            readProcVersionRelease()?.let { release ->
                Log.d(TAG, "Running kernel release (/proc/version): $release")
                parse(release)?.let { return it }
            }
            return try {
                val release = Os.uname().release
                Log.d(TAG, "Running kernel release (uname fallback): $release")
                parse(release)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to read running kernel release", e)
                null
            }
        }

        // "Linux version <release> (builder@host) (compiler) #1 SMP ..."
        private val PROC_VERSION_RELEASE = Regex("""^Linux version (\S+)""")

        /** The kernel release token from `/proc/version`, or null. */
        private fun readProcVersionRelease(): String? = try {
            val line = File("/proc/version").readText().trim()
            PROC_VERSION_RELEASE.find(line)?.groupValues?.get(1)
        } catch (e: Exception) {
            Log.w(TAG, "Could not read /proc/version", e)
            null
        }

        // The Android release in a build fingerprint:
        // brand/product/device:<release>/buildid/... -> the first ":<digits>".
        private val FINGERPRINT_RELEASE = Regex(""":(\d+)""")

        /**
         * Extract the target Android release (e.g. 17) from an OTA build
         * fingerprint. Used pre-download to compare against the running kernel's
         * KMI android release. Returns null if not found.
         */
        fun androidReleaseFromFingerprint(fingerprint: String): Int? =
            FINGERPRINT_RELEASE.find(fingerprint)?.groupValues?.get(1)?.toIntOrNull()

        /**
         * Compare two kernel versions as `major.minor.patch` tuples.
         * Returns a negative number if [a] is older than [b], positive if
         * newer, 0 if equal or incomparable.
         */
        fun compareVersions(a: KmiInfo, b: KmiInfo): Int {
            val am = a.major ?: return 0
            val bm = b.major ?: return 0
            if (am != bm) return am - bm
            val an = a.minor ?: 0
            val bn = b.minor ?: 0
            if (an != bn) return an - bn
            val ap = a.patch ?: 0
            val bp = b.patch ?: 0
            return ap - bp
        }
    }
}
