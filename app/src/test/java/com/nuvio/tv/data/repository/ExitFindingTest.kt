package com.nuvio.tv.data.repository

import com.nuvio.tv.ui.screens.settings.crashCheckKey
import com.nuvio.tv.ui.screens.settings.crashFindingAllowsSend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExitFindingTest {
    private val exitAt = 1_796_500_000_000L

    private fun exit(kind: UnexpectedExitKind) = UnexpectedExit(
        kind = kind, reasonCode = 3, importance = 100, status = 0, description = null, timestampMs = exitAt
    )

    private fun snapshot(lines: List<String>, ageMs: Long = 40_000L) = ArcHeartbeat.Snapshot(exitAt - ageMs, lines)

    /** A 2 GB box with its swap used up and a paused film; Arc 379 MB plus 43 MB swapped, nothing growing. */
    private val pausedFilm2Gb = listOf(
        "Process up: 3900 s",
        "Java heap: 105 of 384 MB",
        "Native heap: 107 MB",
        "Native heap trend: 104, 106, 105, 107, 106, 107, 107, 106, 107, 107 MB",
        "GC last minute: 0 runs, 0 ms",
        "Box memory: 233 MB free, low-memory line 144 MB, low=false, swap free 0 of 599 MB",
        "Box meminfo: MemAvailable 233 MB, Cached 349 MB, SwapFree 0 MB",
        "Memory detail: graphics 83 MB, native 115 MB, code 30 MB, total 379 MB, swapped 43 MB, address space 2900 MB of 4096 MB, java 101 MB, stack 1 MB, other 9 MB, system 20 MB",
        "Playing: yes",
    )

    /** A 907 MB TV, Arc 265 MB of it. */
    private val smallTv = listOf(
        "Java heap: 52 of 512 MB",
        "Native heap: 43 MB",
        "GC last minute: 28 runs, 12572 ms",
        "Box memory: 162 MB free, low-memory line 64 MB, low=false, swap free 174 of 499 MB",
        "Memory detail: graphics 0 MB, native 153 MB, code 24 MB, total 265 MB, swapped 28 MB, address space 2363 MB of 3056 MB, java 61 MB, stack 1 MB, other 2 MB, system 22 MB",
        "Playing: yes",
    )

    /** The same box with Arc smaller: 250 MB plus 30 MB swapped, under a fifth of the box and under 350 MB. */
    private val smallerArc = pausedFilm2Gb.map {
        if (it.startsWith("Memory detail")) it.replace("total 379 MB, swapped 43 MB", "total 250 MB, swapped 30 MB") else it
    }

    @Test
    fun boxShortWhileArcNormalIsFound() {
        val found = ExitRules.lowMemoryArcNormal(exit(UnexpectedExitKind.LowMemory), snapshot(smallerArc), boxTotalMb = 1919L)
        assertEquals(ExitFinding.LowMemory(arcMb = 280L, boxTotalMb = 1919L, spareMb = 89L), found)
        assertEquals("box_low_memory", found!!.key)
    }

    @Test
    fun aDetailReadEarlierInAFilmStillCountsButNotOutsideOne() {
        fun find(readAgoS: Int, playing: Boolean) = ExitRules.lowMemoryArcNormal(
            exit(UnexpectedExitKind.LowMemory),
            snapshot(smallerArc.map {
                when {
                    it.startsWith("Memory detail") -> "$it (read $readAgoS s ago)"
                    it.startsWith("Playing:") -> "Playing: ${if (playing) "yes" else "no"}"
                    else -> it
                }
            }),
            boxTotalMb = 1919L
        )
        assertEquals(280L, find(540, playing = true)?.arcMb)
        assertEquals(280L, find(600, playing = true)?.arcMb)
        assertNull(find(601, playing = true))
        assertNull(find(540, playing = false))
    }

    /** Swapped memory counts, by the same measure as the idle rule: 379 + 43 MB is over 350 MB, so Arc was not small. */
    @Test
    fun pausedFilmOnA2GbBoxCountsSwapAndIsNotCalledNormal() {
        assertNull(ExitRules.lowMemoryArcNormal(exit(UnexpectedExitKind.LowMemory), snapshot(pausedFilm2Gb), boxTotalMb = 1919L))
    }

    @Test
    fun arcWithALargeShareOfASmallTvFindsNothing() {
        assertNull(ExitRules.lowMemoryArcNormal(exit(UnexpectedExitKind.LowMemory), snapshot(smallTv), boxTotalMb = 907L))
    }

    @Test
    fun growingOrLargeArcFindsNothing() {
        val growing = smallerArc.map { if (it.startsWith("Native heap trend")) "Native heap trend: 60, 80, 100, 120, 140, 160 MB" else it }
        assertNull(ExitRules.lowMemoryArcNormal(exit(UnexpectedExitKind.LowMemory), snapshot(growing), 1919L))
        val heapFull = smallerArc.map { if (it.startsWith("Java heap")) "Java heap: 330 of 384 MB" else it }
        assertNull(ExitRules.lowMemoryArcNormal(exit(UnexpectedExitKind.LowMemory), snapshot(heapFull), 1919L))
        assertNull(ExitRules.lowMemoryArcNormal(exit(UnexpectedExitKind.LowMemory), snapshot(smallerArc), 1300L))
    }

    /** Report 1029: the player's buffer held 325 MB against its own 50 MB budget. That is Arc's fault, never the box's. */
    @Test
    fun aBufferOverItsOwnBudgetFindsNothing() {
        val playing = smallerArc + "Buffer: 1080p, budget 50 MB, held 325 of 330 MB"
        assertNull(ExitRules.lowMemoryArcNormal(exit(UnexpectedExitKind.LowMemory), snapshot(playing), 1919L))
        val within = smallerArc + "Buffer: 1080p, budget 120 MB, held 80 of 90 MB"
        assertEquals(280L, ExitRules.lowMemoryArcNormal(exit(UnexpectedExitKind.LowMemory), snapshot(within), 1919L)?.arcMb)
    }

    /** Report 1026: 1,080 picture buffers, 916 MB. Graphics memory can be missing from Arc's size, so it counts on its own. */
    @Test
    fun manyPictureBuffersFindNothing() {
        val posters = smallerArc + "Picture buffers: 1080, under 1 MB 1000, 1-8 MB 70, 8 MB and up 10, total 916 MB"
        assertNull(ExitRules.lowMemoryArcNormal(exit(UnexpectedExitKind.LowMemory), snapshot(posters), 1919L))
        val unsized = smallerArc + "Picture buffers: 400, sizes not shown on this box"
        assertNull(ExitRules.lowMemoryArcNormal(exit(UnexpectedExitKind.LowMemory), snapshot(unsized), 1919L))
        val few = smallerArc + "Picture buffers: 40, under 1 MB 30, 1-8 MB 10, 8 MB and up 0, total 22 MB"
        assertEquals(280L, ExitRules.lowMemoryArcNormal(exit(UnexpectedExitKind.LowMemory), snapshot(few), 1919L)?.arcMb)
    }

    @Test
    fun aProvenLowMemoryFindingHasNoSend() {
        assertFalse(crashFindingAllowsSend(ExitFinding.LowMemory(250L, 1919L, 80L)))
        assertTrue(crashFindingAllowsSend(ExitFinding.FirmwareCrash("dvfp-vsync", false, "Ugoos AM9")))
    }

    @Test
    fun boxWithRoomOrAnOldSnapshotFindsNothing() {
        val roomy = smallerArc.map { if (it.startsWith("Box memory")) "Box memory: 2276 MB free, low-memory line 144 MB, low=false, swap free 772 of 1147 MB" else it }
        assertNull(ExitRules.lowMemoryArcNormal(exit(UnexpectedExitKind.LowMemory), snapshot(roomy), 1919L))
        assertNull(ExitRules.lowMemoryArcNormal(exit(UnexpectedExitKind.LowMemory), snapshot(smallerArc, ageMs = 300_000L), 1919L))
        assertNull(ExitRules.lowMemoryArcNormal(exit(UnexpectedExitKind.NativeCrash), snapshot(smallerArc), 1919L))
        assertNull(ExitRules.lowMemoryArcNormal(exit(UnexpectedExitKind.LowMemory), null, 1919L))
    }

    private val own = setOf("libffmpegJNI.so", "libmpv.so", "libass.so", "libc++_shared.so", "libthumbnative.so")
    private val sk1Fingerprint = "Droidlogic/franklin/franklin:14/UD2A.240505.001.W1/eng.ugoos.20261202.145439:userdebug/test-keys"

    /** A native crash on the firmware's dvfp-vsync thread when Dolby Vision playback stops. */
    private val dvfpCrash = listOf(
        "Signal 11 (SIGSEGV), code 1 (SEGV_MAPERR)",
        "Thread: dvfp-vsync",
        "#00 pc 00000000afbc7af8  <unknown>",
        "#01 pc 0000000000089149  libgui.so (android::Choreographer::dispatchVsync(long long, android::PhysicalDisplayId, unsigned int, android::gui::VsyncEventData)+596)",
        "#02 pc 000000000008c5ff  libgui.so (android::DisplayEventDispatcher::handleEvent(int, int, void*)+146)",
        "#03 pc 000000000001f70b  libutils.so (android::Looper::pollInner(int)+1066)",
        "#04 pc 000000000001f285  libutils.so (android::Looper::pollOnce(int, int*, int*, void**)+64)",
        "#05 pc 000000000002002f  libandroid.so (ALooper_pollOnce+54)",
        "#06 pc 00000000afbc7adb  <unknown>",
    )

    @Test
    fun firmwareCrashOnUgoosTestFirmwareIsFound() {
        val found = ExitRules.firmwareCrash(dvfpCrash, own, sk1Fingerprint, "UD2A.240505.001.W1", "UGOOS", "UGOOS", "SK1")
        assertEquals(ExitFinding.FirmwareCrash(thread = "dvfp-vsync", testFirmware = true, boxName = "Ugoos SK1"), found)
        assertEquals("firmware_crash", found!!.key)
        assertFalse(ExitRules.boxRuntimeCrash(dvfpCrash, nativeCrashes = 3, ownLibraries = own))
    }

    @Test
    fun testFirmwareOnAnotherBrandNameStillCounts() {
        val am8 = "Droidlogic/franklin/franklin:14/UD2A.240505.001.W1/eng.ugoos.20261202.160852:userdebug/test-keys"
        val found = ExitRules.firmwareCrash(dvfpCrash, own, am8, null, "Droidlogic", "Amlogic", "AM8")
        assertEquals(ExitFinding.FirmwareCrash("dvfp-vsync", true, "Ugoos AM8"), found)
    }

    @Test
    fun releaseFirmwareOnAUgoosBoxIsNotCalledTestFirmware() {
        val release = "UGOOS/am9/am9:14/UD2A/20261001:user/release-keys"
        assertEquals(
            ExitFinding.FirmwareCrash("dvfp-vsync", false, "Ugoos AM9 PRO"),
            ExitRules.firmwareCrash(dvfpCrash, own, release, null, "UGOOS", "UGOOS", "AM9 PRO")
        )
    }

    @Test
    fun otherBoxesOtherThreadsAndArcFramesFindNothing() {
        val streamer = "google/kirkwood/kirkwood:14/UTTK.240301.004/11550016:user/release-keys"
        assertNull(ExitRules.firmwareCrash(dvfpCrash, own, streamer, null, "google", "Google", "Google TV Streamer"))
        val otherThread = dvfpCrash.map { if (it.startsWith("Thread:")) "Thread: RenderThread" else it }
        assertNull(ExitRules.firmwareCrash(otherThread, own, sk1Fingerprint, null, "UGOOS", "UGOOS", "SK1"))
        val arcFrame = dvfpCrash + "#07 pc 000000000013c7c0  libffmpegJNI.so (ff_mlp_filter_channel_arm+13660)"
        assertNull(ExitRules.firmwareCrash(arcFrame, own, sk1Fingerprint, null, "UGOOS", "UGOOS", "SK1"))
        val noFrames = dvfpCrash.take(2)
        assertNull(ExitRules.firmwareCrash(noFrames, own, sk1Fingerprint, null, "UGOOS", "UGOOS", "SK1"))
        assertNull(ExitRules.firmwareCrash(dvfpCrash, emptySet(), sk1Fingerprint, null, "UGOOS", "UGOOS", "SK1"))
    }

    @Test
    fun theCheckKeyTheReportCarries() {
        val memory = ExitFinding.LowMemory(379L, 1919L, 89L)
        assertEquals("box_low_memory", crashCheckKey(boxRuntime = false, found = memory))
        assertEquals(ExitRules.BOX_RUNTIME_CHECK, crashCheckKey(boxRuntime = true, found = memory))
        assertNull(crashCheckKey(boxRuntime = false, found = null))
    }
}
