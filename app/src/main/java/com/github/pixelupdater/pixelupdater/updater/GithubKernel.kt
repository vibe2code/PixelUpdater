/*
 * SPDX-FileCopyrightText: 2026 Pixel Updater contributors
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.github.pixelupdater.pixelupdater.updater

import android.util.Log
import com.github.pixelupdater.pixelupdater.BuildConfig
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Reads the latest kernel release of a custom-kernel GitHub repository (by
 * default the heybooboo kernel) through the public, unauthenticated GitHub
 * REST API.
 *
 * Only release metadata is fetched; nothing is downloaded or flashed. The
 * single request keeps well inside the 60-requests/hour unauthenticated rate
 * limit as long as callers honour their check interval.
 */
object GithubKernel {
    private val TAG = GithubKernel::class.java.simpleName

    private const val API_BASE = "https://api.github.com/repos"
    private const val TIMEOUT_MS = 20_000

    // "owner/name" with the characters GitHub actually allows in each segment.
    private val REPO_RE = Regex("""^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$""")

    // Lines in a release body that call out a companion component version,
    // e.g. "Updated KernelSU Next to v3.4.2" or "SUSFS v1.5.9". The lazy
    // gap stays on one line so the version belongs to the named component.
    private val COMPONENT_RE = Regex(
        """(KernelSU(?:\s+Next)?|SUSFS)\b[^\n]*?\bv?(\d+(?:\.\d+)+)""",
        RegexOption.IGNORE_CASE,
    )

    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class AssetJson(
        val name: String? = null,
        val browser_download_url: String? = null,
    )

    @Serializable
    private data class ReleaseJson(
        val tag_name: String? = null,
        val name: String? = null,
        val body: String? = null,
        val html_url: String? = null,
        val published_at: String? = null,
        val prerelease: Boolean = false,
        val draft: Boolean = false,
        val assets: List<AssetJson> = emptyList(),
    )

    /** A component (e.g. KernelSU, SUSFS) and the version a release mentions. */
    data class Component(val name: String, val version: String)

    /** A downloadable release asset. */
    data class Asset(val name: String, val url: String)

    data class Release(
        val tag: String,
        val name: String?,
        val body: String?,
        val url: String?,
        val publishedAt: String?,
        val prerelease: Boolean,
        /** Kernel version and KMI, merged from the tag and the release body. */
        val kmi: KmiInfo,
        /** Companion components the release notes mention a version for. */
        val components: List<Component>,
        /** Downloadable assets attached to the release. */
        val assets: List<Asset>,
    ) {
        /**
         * The AnyKernel3-style flashable zip (repacks the kernel into a boot
         * image; SPL-agnostic), preferred over the fastboot `.img`. Returns
         * `null` when the release has no suitable zip.
         */
        fun flashableZip(): Asset? {
            val zips = assets.filter {
                it.name.endsWith(".zip", ignoreCase = true) &&
                    !it.name.endsWith(".zip.sig", ignoreCase = true)
            }
            // Prefer a zip whose name matches the tag; else the first zip.
            return zips.firstOrNull { it.name.contains(tag, ignoreCase = true) }
                ?: zips.firstOrNull()
        }
    }

    fun isValidRepo(repo: String): Boolean = REPO_RE.matches(repo.trim())

    /**
     * Fetch the most recent usable release of [repo] (format `owner/name`).
     *
     * Returns `null` on any network error, rate limit, bad repo, or when the
     * repository has no suitable release. Prereleases are skipped unless
     * [allowPrerelease] is set or no stable release exists.
     */
    fun fetchLatest(repo: String, allowPrerelease: Boolean = false): Release? {
        val cleaned = repo.trim()
        if (!isValidRepo(cleaned)) {
            Log.w(TAG, "Refusing to query invalid repo: $repo")
            return null
        }

        val body = try {
            httpGet("$API_BASE/$cleaned/releases?per_page=15")
        } catch (e: Exception) {
            Log.w(TAG, "Failed to query releases for $cleaned", e)
            return null
        } ?: return null

        val releases = try {
            json.decodeFromString<List<ReleaseJson>>(body)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to parse releases JSON for $cleaned", e)
            return null
        }

        val usable = releases.filter { !it.draft && it.tag_name != null }
        val chosen = usable.firstOrNull { !it.prerelease || allowPrerelease }
            ?: usable.firstOrNull()
            ?: return null

        return toRelease(chosen)
    }

    private fun toRelease(r: ReleaseJson): Release {
        val tag = r.tag_name!!
        // The kernel version is most reliable in the tag/name; the KMI
        // (android release + series) usually only appears in the body.
        val fromTag = KmiInfo.parse(tag)
        val fromBody = KmiInfo.parse(listOfNotNull(r.name, r.body).joinToString("\n"))
        val merged = KmiInfo(
            raw = tag,
            major = fromTag.major ?: fromBody.major,
            minor = fromTag.minor ?: fromBody.minor,
            patch = fromTag.patch ?: fromBody.patch,
            androidRelease = fromBody.androidRelease ?: fromTag.androidRelease,
            kmiGeneration = fromBody.kmiGeneration ?: fromTag.kmiGeneration,
        )

        val components = r.body?.let { extractComponents(it) } ?: emptyList()

        val assets = r.assets.mapNotNull { a ->
            val n = a.name
            val u = a.browser_download_url
            if (n != null && u != null) Asset(n, u) else null
        }

        return Release(
            tag = tag,
            name = r.name,
            body = r.body,
            url = r.html_url,
            publishedAt = r.published_at,
            prerelease = r.prerelease,
            kmi = merged,
            components = components,
            assets = assets,
        )
    }

    /**
     * Download [url] to [dest] (overwriting). Follows GitHub's redirect to the
     * CDN. Returns true on a complete download of a non-trivial file.
     */
    fun download(url: String, dest: File): Boolean {
        var current = url
        try {
            // Follow up to a few redirects manually (GitHub -> codeload/S3).
            for (hop in 0 until 5) {
                val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = TIMEOUT_MS
                    readTimeout = 60_000
                    instanceFollowRedirects = false
                    setRequestProperty("User-Agent", "${BuildConfig.APPLICATION_ID}/${BuildConfig.VERSION_NAME}")
                }
                val code = conn.responseCode
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location")
                    conn.disconnect()
                    if (loc.isNullOrEmpty()) {
                        Log.w(TAG, "Redirect without Location for $current")
                        return false
                    }
                    current = loc
                    continue
                }
                if (code != HttpURLConnection.HTTP_OK) {
                    Log.w(TAG, "Download got HTTP $code for $current")
                    conn.disconnect()
                    return false
                }
                conn.inputStream.use { input ->
                    dest.outputStream().use { output ->
                        input.copyTo(output, 64 * 1024)
                    }
                }
                conn.disconnect()
                val ok = dest.length() > 1024
                if (!ok) Log.w(TAG, "Downloaded file too small: ${dest.length()} bytes")
                return ok
            }
            Log.w(TAG, "Too many redirects downloading $url")
            return false
        } catch (e: Exception) {
            Log.w(TAG, "Download failed for $url", e)
            return false
        }
    }

    /** Pull "KernelSU Next v3.4.2", "SUSFS v1.5.9" style mentions from notes. */
    fun extractComponents(body: String): List<Component> {
        val seen = LinkedHashMap<String, Component>()
        for (m in COMPONENT_RE.findAll(body)) {
            val name = m.groupValues[1].trim().replace(Regex("""\s+"""), " ")
            val version = m.groupValues[2]
            // Keep the first (usually the headline) version per component name.
            seen.putIfAbsent(name.lowercase(), Component(name, version))
        }
        return seen.values.toList()
    }

    private fun httpGet(url: String): String? {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            // GitHub requires a User-Agent. Use the app identity only; never
            // anything that identifies the user.
            setRequestProperty("User-Agent", "${BuildConfig.APPLICATION_ID}/${BuildConfig.VERSION_NAME}")
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        }

        return try {
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_FORBIDDEN) {
                // 403 from the API is almost always the rate limit.
                Log.w(TAG, "GitHub API returned 403 (rate limited?) for $url")
                return null
            }
            if (code != HttpURLConnection.HTTP_OK) {
                Log.w(TAG, "GitHub API returned $code for $url")
                return null
            }
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}
