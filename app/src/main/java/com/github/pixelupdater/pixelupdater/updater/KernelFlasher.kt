/*
 * SPDX-FileCopyrightText: 2026 Pixel Updater contributors
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.github.pixelupdater.pixelupdater.updater

import android.content.Context
import android.util.Log
import com.github.pixelupdater.pixelupdater.Preferences
import java.io.File
import java.util.zip.ZipFile

/**
 * Stage 2 helper: fetch the custom kernel release and pull its kernel image out
 * of the AnyKernel3 zip, ready for [UpdaterThread] to write into the inactive
 * slot with magiskboot.
 *
 * This does the network + archive work only. It never touches a partition — the
 * actual boot write lives in [UpdaterThread] where the root-shell/magiskboot
 * infrastructure is. The whole Stage-2 path is gated behind
 * [Preferences.kernelAutoFlash] (off by default).
 */
object KernelFlasher {
    private val TAG = KernelFlasher::class.java.simpleName

    // Candidate kernel-image entry names inside an AnyKernel3 zip, best first.
    private val IMAGE_NAMES = listOf(
        "Image", "Image.gz", "Image.lz4", "Image.gz-dtb", "Image.lz4-dtb",
        "Image-dtb", "zImage", "zImage-dtb", "kernel",
    )

    data class Prepared(
        val image: File,
        /** Original entry name, so the caller can decompress if needed. */
        val imageEntryName: String,
        val release: GithubKernel.Release,
    )

    /**
     * Fetch the latest release of [Preferences.kernelRepo], download its
     * flashable zip, and extract the kernel image. Returns `null` on any
     * failure. Writes into [Context.getCacheDir].
     */
    fun prepare(context: Context, prefs: Preferences): Prepared? {
        val release = GithubKernel.fetchLatest(prefs.kernelRepo)
        if (release == null) {
            Log.w(TAG, "No kernel release found for ${prefs.kernelRepo}")
            return null
        }
        val asset = release.flashableZip()
        if (asset == null) {
            Log.w(TAG, "Release ${release.tag} has no flashable .zip asset")
            return null
        }

        val dir = File(context.cacheDir, "kernelflash")
        dir.deleteRecursively()
        dir.mkdirs()

        val zip = File(dir, "kernel.zip")
        if (!GithubKernel.download(asset.url, zip)) {
            Log.w(TAG, "Failed to download ${asset.name}")
            return null
        }
        Log.i(TAG, "Downloaded ${asset.name} (${zip.length()} bytes)")

        val extracted = extractKernelImage(zip, dir)
        if (extracted == null) {
            Log.w(TAG, "No kernel image found inside ${asset.name}")
            return null
        }

        return Prepared(extracted.first, extracted.second, release)
    }

    /**
     * Find and extract the kernel image entry from an AnyKernel3 [zip] into
     * [destDir]. Returns the extracted file and the original entry name, or
     * `null` if none matched.
     */
    fun extractKernelImage(zip: File, destDir: File): Pair<File, String>? {
        ZipFile(zip).use { zf ->
            // Prefer an exact basename match in IMAGE_NAMES order; entries may
            // sit at the zip root or under a subdirectory.
            for (candidate in IMAGE_NAMES) {
                val e = zf.entries()
                while (e.hasMoreElements()) {
                    val entry = e.nextElement()
                    if (entry.isDirectory) continue
                    if (entry.name.substringAfterLast('/') != candidate) continue
                    val out = File(destDir, "kernelimage")
                    zf.getInputStream(entry).use { input ->
                        out.outputStream().use { output -> input.copyTo(output, 64 * 1024) }
                    }
                    if (out.length() > 1024) {
                        Log.i(TAG, "Extracted kernel image '${entry.name}' (${out.length()} bytes)")
                        return out to candidate
                    }
                }
            }
        }
        return null
    }
}
