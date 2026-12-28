package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PlaybackDiskWritesInventoryTest {

    @Test
    fun `the player writes to storage only where the list says`() {
        val found = scannedFiles().flatMap { (path, file) -> writeSites(path, file.readText()) }
        val added = found.toMutableList().apply { EXPECTED_WRITES.forEach { remove(it) } }
        val vanished = EXPECTED_WRITES.toMutableList().apply { found.forEach { remove(it) } }
        assertTrue(
            buildString {
                appendLine("The storage writes in the player code changed.")
                if (added.isNotEmpty()) appendLine("New: " + added.sorted().joinToString("\n     "))
                if (vanished.isNotEmpty()) appendLine("Gone: " + vanished.sorted().joinToString("\n      "))
                append("Check which thread a new write runs on and what cleans its file up, then update EXPECTED_WRITES.")
            },
            added.isEmpty() && vanished.isEmpty()
        )
    }

    @Test
    fun `the player opens only the listed shared preference files`() {
        val names = scannedFiles().flatMap { (_, file) ->
            val text = file.readText()
            val code = codeOnly(text)
            SHARED_PREFERENCES.findAll(text)
                .filter { code[it.range.first] == text[it.range.first] }
                .map { match ->
                    match.groups[1]?.value ?: match.groupValues[2].let { name ->
                        Regex("""\bval\s+$name\s*=\s*"([^"]+)"""").find(text)?.groupValues?.get(1) ?: "?$name"
                    }
                }
                .toList()
        }.toSortedSet()
        assertEquals(EXPECTED_SHARED_PREFERENCES.toSortedSet(), names)
    }

    private fun scannedFiles(): List<Pair<String, File>> {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val base = File(root, "com/nuvio/tv")
        val inDirectories = SCANNED_DIRECTORIES.flatMap { dir ->
            File(base, dir).walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        }
        val extra = EXTRA_FILES.map { path ->
            File(base, path).also { assertTrue("missing $path", it.isFile) }
        }
        return (inDirectories + extra).map { it.relativeTo(base).invariantSeparatorsPath to it }
    }

    private fun writeSites(path: String, text: String): List<String> {
        val rawLines = text.split('\n')
        val codeLines = codeOnly(text).split('\n')
        val sites = mutableListOf<String>()
        rawLines.forEachIndexed { index, line ->
            for ((name, pattern) in WRITE_CALLS) {
                for (match in pattern.findAll(line)) {
                    val at = match.range.first
                    if (codeLines[index][at] != line[at]) continue
                    sites += "$path: $name in ${enclosingFunction(codeLines, index, at)}"
                }
            }
        }
        return sites
    }

    private fun enclosingFunction(codeLines: List<String>, index: Int, column: Int): String {
        FUNCTION.findAll(codeLines[index].substring(0, column)).lastOrNull()?.let { return it.groupValues[1] }
        for (i in index - 1 downTo 0) {
            FUNCTION.findAll(codeLines[i]).lastOrNull()?.let { return it.groupValues[1] }
        }
        return "<top level>"
    }

    /** The text with comments and string contents blanked, same length and line breaks. */
    private fun codeOnly(text: String): String {
        val out = text.toCharArray()
        val n = text.length
        val stack = ArrayList<IntArray>()
        stack.add(intArrayOf(CODE, -1))
        fun blank(k: Int) {
            if (out[k] != '\n') out[k] = ' '
        }
        var i = 0
        while (i < n) {
            val top = stack[stack.size - 1]
            val c = text[i]
            when (top[0]) {
                CODE -> when {
                    text.startsWith("//", i) -> {
                        while (i < n && text[i] != '\n') {
                            blank(i)
                            i++
                        }
                    }
                    text.startsWith("/*", i) -> {
                        var depth = 1
                        blank(i)
                        blank(i + 1)
                        i += 2
                        while (i < n && depth > 0) {
                            if (text.startsWith("/*", i)) {
                                depth++
                                blank(i)
                                blank(i + 1)
                                i += 2
                            } else if (text.startsWith("*/", i)) {
                                depth--
                                blank(i)
                                blank(i + 1)
                                i += 2
                            } else {
                                blank(i)
                                i++
                            }
                        }
                    }
                    text.startsWith("\"\"\"", i) -> {
                        stack.add(intArrayOf(RAW, 0))
                        i += 3
                    }
                    c == '"' -> {
                        stack.add(intArrayOf(STRING, 0))
                        i++
                    }
                    c == '\'' -> {
                        var j = if (i + 1 < n && text[i + 1] == '\\') i + 3 else i + 2
                        while (j < n && text[j] != '\'' && text[j] != '\n') j++
                        for (k in i + 1 until minOf(j, n)) blank(k)
                        i = j + 1
                    }
                    else -> {
                        if (top[1] >= 0 && c == '{') {
                            top[1]++
                        } else if (top[1] >= 0 && c == '}') {
                            if (top[1] == 0) stack.removeAt(stack.size - 1) else top[1]--
                        }
                        i++
                    }
                }
                STRING -> when {
                    c == '\\' -> {
                        blank(i)
                        if (i + 1 < n) blank(i + 1)
                        i += 2
                    }
                    c == '"' -> {
                        stack.removeAt(stack.size - 1)
                        i++
                    }
                    text.startsWith("\${", i) -> {
                        stack.add(intArrayOf(CODE, 0))
                        i += 2
                    }
                    c == '\n' -> {
                        stack.removeAt(stack.size - 1)
                        i++
                    }
                    else -> {
                        blank(i)
                        i++
                    }
                }
                else -> when {
                    text.startsWith("\"\"\"", i) -> {
                        stack.removeAt(stack.size - 1)
                        i += 3
                    }
                    text.startsWith("\${", i) -> {
                        stack.add(intArrayOf(CODE, 0))
                        i += 2
                    }
                    else -> {
                        blank(i)
                        i++
                    }
                }
            }
        }
        return String(out)
    }

    private companion object {
        const val CODE = 0
        const val STRING = 1
        const val RAW = 2

        val SCANNED_DIRECTORIES = listOf("core/player", "ui/screens/player")

        val EXTRA_FILES = listOf(
            "core/cloud/CloudLibraryPlaybackProgressStore.kt",
            "core/recommendations/ProgramBuilder.kt",
            "core/sync/WatchStateMutationStore.kt",
            "core/usenet/UsenetStartupDiagnostics.kt",
            "data/floppy/FloppyPlayLedger.kt",
            "data/local/AudioDelayRouteDataStore.kt",
            "data/local/DeviceLocalPlayerPreferences.kt",
            "data/local/ProfileDataStoreFactory.kt",
            "data/local/StreamLinkCacheDataStore.kt",
            "data/local/TrackPreferenceDataStore.kt",
            "data/local/WatchProgressPreferences.kt",
            "data/repository/ArcCrashFile.kt",
            "data/repository/ArcHeartbeat.kt",
            "data/repository/ArcMainWatchdog.kt",
            "data/repository/ReportOutbox.kt"
        )

        val WRITE_CALLS = listOf(
            "FileOutputStream" to Regex("""\bFileOutputStream\("""),
            "outputStream" to Regex("""\.outputStream\("""),
            "writeText" to Regex("""\.writeText\("""),
            "writeBytes" to Regex("""\.writeBytes\("""),
            "appendText" to Regex("""\.appendText\("""),
            "appendBytes" to Regex("""\.appendBytes\("""),
            "bufferedWriter" to Regex("""\.bufferedWriter\("""),
            "RandomAccessFile rw" to Regex("""\bRandomAccessFile\([^)]*"rw[sd]?""""),
            "createTempFile" to Regex("""\bcreateTempFile\("""),
            "createNewFile" to Regex("""\.createNewFile\("""),
            "copyTo file" to Regex("""\.copyTo\([^)]*overwrite"""),
            "SimpleCache" to Regex("""\bSimpleCache\("""),
            "edit()" to Regex("""\.edit\(\)"""),
            "edit {}" to Regex("""\.edit\s*\{"""),
            "updateData" to Regex("""\.updateData\s*\{"""),
            "contentResolver" to Regex("""\bcontentResolver\.(?:insert|update)\(""")
        )

        val FUNCTION = Regex("""\bfun\b[^(=]*?(\w+)\s*\(""")

        val SHARED_PREFERENCES = Regex("""\bgetSharedPreferences\(\s*(?:"([^"]+)"|(\w+))""")

        val EXPECTED_SHARED_PREFERENCES = listOf(
            "arc_display_hints",
            "arc_last_episode_rate",
            "arc_switch_sound",
            "auto_speedup_hosts",
            "cloud_library_playback_progress",
            "external_playback_pending",
            "floppy_plays",
            "mpv_direct_decoding",
            "nuvio_audio_sync",
            "nuvio_audio_sync_settings",
            "nuvio_tv_autosync",
            "seek_thumbs_copy",
            "seek_thumbs_hw",
            "seek_thumbs_multirange2",
            "seek_thumbs_rate",
            "speech_subtitles",
            "thumb_connections",
            "usenet_startup_diagnostics"
        )

        val EXPECTED_WRITES = listOf(
            "core/cloud/CloudLibraryPlaybackProgressStore.kt: edit() in save",
            "core/player/AllocationRecorder.kt: writeBytes in sample",
            "core/player/ExternalPlaybackTracker.kt: edit() in clearPersistedMetadata",
            "core/player/ExternalPlaybackTracker.kt: edit() in persistAutoNextState",
            "core/player/ExternalPlaybackTracker.kt: edit() in persistMetadata",
            "core/player/ExternalPlaybackTracker.kt: edit() in persistStartPosition",
            "core/player/FrameRateUtils.kt: FileOutputStream in probeHlsSegmentFile",
            "core/player/FrameRateUtils.kt: RandomAccessFile rw in decryptHlsAes128SegmentFile",
            "core/player/FrameRateUtils.kt: RandomAccessFile rw in fetchHlsSegmentToFile",
            "core/player/FrameRateUtils.kt: RandomAccessFile rw in fetchHttpRangeToFile",
            "core/player/FrameRateUtils.kt: RandomAccessFile rw in patchMdatHeaderForCompactMp4",
            "core/player/FrameRateUtils.kt: appendBytes in probeHlsFmp4SegmentRemote",
            "core/player/FrameRateUtils.kt: bufferedWriter in flushPersistedCache",
            "core/player/FrameRateUtils.kt: createTempFile in detectFrameRateWithOkHttpProbe",
            "core/player/FrameRateUtils.kt: createTempFile in probeEncryptedHlsSegment",
            "core/player/FrameRateUtils.kt: createTempFile in probeHlsFmp4Segment",
            "core/player/ImportedSubtitleFonts.kt: writeBytes in write",
            "core/player/MatroskaAfrProbe.kt: RandomAccessFile rw in appendStubClusterForHeadProbe",
            "core/player/MatroskaAfrProbe.kt: RandomAccessFile rw in truncateToSafePrefix",
            "core/player/SubtitleFileCache.kt: copyTo file in shareSubtitleFile",
            "core/player/SubtitleFileCache.kt: writeText in downloadToCache",
            "core/player/amlfel/AmlDvOutput.kt: writeText in apply",
            "core/player/thumbnail/ConnectionLedger.kt: edit() in forget",
            "core/player/thumbnail/ConnectionLedger.kt: edit() in save",
            "core/player/thumbnail/CopyFirst.kt: edit() in put",
            "core/player/thumbnail/HardwareThumbDecoder.kt: edit() in put",
            "core/player/thumbnail/MultiRangeSupport.kt: edit() in save",
            "core/player/thumbnail/PrepareRateBook.kt: edit() in note",
            "core/player/thumbnail/SeekThumbnailEngine.kt: writeBytes in tapOffer",
            "core/player/thumbnail/SeekThumbnailPreferences.kt: edit {} in setHardware",
            "core/player/thumbnail/SeekThumbnailPreferences.kt: edit {} in setMode",
            "core/player/thumbnail/SeekThumbnailPreferences.kt: edit {} in setPrepareMode",
            "core/player/thumbnail/ThumbStore.kt: FileOutputStream in putCompressed",
            "core/player/thumbnail/ThumbStore.kt: appendBytes in put",
            "core/player/thumbnail/ThumbStore.kt: createNewFile in markComplete",
            "core/player/thumbnail/ThumbStore.kt: outputStream in writeIndex",
            "core/recommendations/ProgramBuilder.kt: contentResolver in upsertWatchNextProgram",
            "core/recommendations/ProgramBuilder.kt: contentResolver in upsertWatchNextProgram",
            "core/sync/WatchStateMutationStore.kt: edit {} in acknowledgeProgressDeletes",
            "core/sync/WatchStateMutationStore.kt: edit {} in acknowledgeProgressUpserts",
            "core/sync/WatchStateMutationStore.kt: edit {} in acknowledgeWatchedDeletes",
            "core/sync/WatchStateMutationStore.kt: edit {} in acknowledgeWatchedUpserts",
            "core/sync/WatchStateMutationStore.kt: edit {} in queueProgressDeletes",
            "core/sync/WatchStateMutationStore.kt: edit {} in queueProgressUpserts",
            "core/sync/WatchStateMutationStore.kt: edit {} in queueWatchedDeletes",
            "core/sync/WatchStateMutationStore.kt: edit {} in queueWatchedUpserts",
            "core/usenet/UsenetStartupDiagnostics.kt: edit() in complete",
            "data/floppy/FloppyPlayLedger.kt: edit() in clear",
            "data/floppy/FloppyPlayLedger.kt: edit() in write",
            "data/local/AudioDelayRouteDataStore.kt: edit {} in saveDelayMs",
            "data/local/DeviceLocalPlayerPreferences.kt: edit {} in addTunnelFrameReportDecoder",
            "data/local/DeviceLocalPlayerPreferences.kt: edit {} in setAspectMode",
            "data/local/DeviceLocalPlayerPreferences.kt: edit {} in setMenuButton",
            "data/local/DeviceLocalPlayerPreferences.kt: edit {} in setPlayerStatsHudActive",
            "data/local/DeviceLocalPlayerPreferences.kt: edit {} in setPlayerStatsHudButtonEnabled",
            "data/local/DeviceLocalPlayerPreferences.kt: edit {} in setReleaseDecoderOnBackground",
            "data/local/DeviceLocalPlayerPreferences.kt: edit {} in setRemoteButtons",
            "data/local/DeviceLocalPlayerPreferences.kt: edit {} in setTransparentLetterbox",
            "data/local/DeviceLocalPlayerPreferences.kt: edit {} in setTunneledSurfaceFill",
            "data/local/DeviceLocalPlayerPreferences.kt: edit {} in setZeroDoviLevel5",
            "data/local/ProfileDataStoreFactory.kt: createNewFile in prepareStoreFile",
            "data/local/ProfileDataStoreFactory.kt: edit {} in clearProfileScopedData",
            "data/local/ProfileDataStoreFactory.kt: edit {} in retireStores",
            "data/local/ProfileDataStoreFactory.kt: updateData in updateData",
            "data/local/ProfileDataStoreFactory.kt: writeBytes in writeShadowCopy",
            "data/local/StreamLinkCacheDataStore.kt: edit {} in getValid",
            "data/local/StreamLinkCacheDataStore.kt: edit {} in remove",
            "data/local/StreamLinkCacheDataStore.kt: edit {} in rewriteNzbUrls",
            "data/local/StreamLinkCacheDataStore.kt: edit {} in save",
            "data/local/TrackPreferenceDataStore.kt: edit {} in save",
            "data/local/TrackPreferenceDataStore.kt: edit {} in savePlaybackSpeed",
            "data/local/TrackPreferenceDataStore.kt: edit {} in saveSubtitleDelayMs",
            "data/local/WatchProgressPreferences.kt: edit {} in advanceLastSuccessfulPushMs",
            "data/local/WatchProgressPreferences.kt: edit {} in clearAll",
            "data/local/WatchProgressPreferences.kt: edit {} in clearAllPreservingNonTraktIds",
            "data/local/WatchProgressPreferences.kt: edit {} in clearBucketLocked",
            "data/local/WatchProgressPreferences.kt: edit {} in ensureStorageLocked",
            "data/local/WatchProgressPreferences.kt: edit {} in saveProgress",
            "data/local/WatchProgressPreferences.kt: edit {} in setDeltaState",
            "data/local/WatchProgressPreferences.kt: edit {} in updateArtworkIfPresent",
            "data/local/WatchProgressPreferences.kt: edit {} in writeBucketLocked",
            "data/repository/ArcCrashFile.kt: writeText in save",
            "data/repository/ArcHeartbeat.kt: copyTo file in keep",
            "data/repository/ArcHeartbeat.kt: writeText in patchIntro",
            "data/repository/ArcHeartbeat.kt: writeText in write",
            "data/repository/ArcHeartbeat.kt: writeText in writeEarly",
            "data/repository/ArcMainWatchdog.kt: writeText in watch",
            "data/repository/ReportOutbox.kt: writeBytes in save",
            "ui/screens/player/HostSpeeds.kt: edit() in noteLimit",
            "ui/screens/player/HostSpeeds.kt: edit() in put",
            "ui/screens/player/LastEpisodeRate.kt: edit() in count",
            "ui/screens/player/MpvAddonSubtitleFile.kt: writeText in writeMpvAddonSubtitleFile",
            "ui/screens/player/MpvDirectDecoding.kt: edit() in recordRefusal",
            "ui/screens/player/MpvDirectDecoding.kt: edit() in recordWorked",
            "ui/screens/player/PlayerMediaSourceFactory.kt: SimpleCache in createVodCache",
            "ui/screens/player/PlayerRuntimeControllerAutomaticSubtitleSync.kt: writeText in writeMpvAutoSyncedSubtitle",
            "ui/screens/player/PlayerRuntimeControllerQmsHint.kt: edit() in takeFirstTime",
            "ui/screens/player/SubtitleFonts.kt: copyTo file in syncImportedMpvSubtitleFonts",
            "ui/screens/player/SubtitleFonts.kt: outputStream in installMpvFallbackFont",
            "ui/screens/player/SubtitleFonts.kt: writeBytes in prepareMpvSubtitleFonts",
            "ui/screens/player/SubtitleFonts.kt: writeText in prepareMpvSubtitleFonts",
            "ui/screens/player/SubtitleFonts.kt: writeText in installMpvFallbackFont",
            "ui/screens/player/SwitchSound.kt: edit() in remember",
            "ui/screens/player/audiosync/AudioSubtitleSyncController.kt: edit() in store",
            "ui/screens/player/audiosync/AudioSyncFallback.kt: edit() in initialize",
            "ui/screens/player/audiosync/AudioSyncFallback.kt: edit() in initialize",
            "ui/screens/player/audiosync/AudioSyncFallback.kt: writeText in writeMpvCopy",
            "ui/screens/player/audiosync/asr/AsrModelFiles.kt: FileOutputStream in saveVerified",
            "ui/screens/player/audiosync/asr/AsrModelFiles.kt: writeText in provider",
            "ui/screens/player/autosync/AutoSyncPreferences.kt: edit() in setEnabled",
            "ui/screens/player/autosync/AutoSyncPreferences.kt: edit() in setSyncToleranceMs",
            "ui/screens/player/speechsubs/ParakeetModel.kt: edit() in markTooSlow",
            "ui/screens/player/speechsubs/ParakeetModel.kt: edit() in setSwitchedOn",
            "ui/screens/player/speechsubs/SpeechSubtitleEngine.kt: writeText in save"
        )
    }
}
