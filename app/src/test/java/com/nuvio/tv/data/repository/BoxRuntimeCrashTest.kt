package com.nuvio.tv.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BoxRuntimeCrashTest {
    private val own = setOf("libffmpegJNI.so", "libmpv.so", "libass.so", "libc++_shared.so", "libthumbnative.so")

    private val profileSaver757 = listOf(
        "Signal 11 (SIGSEGV), code 1 (SEGV_MAPERR)",
        "Thread: Profile Saver",
        "#00 pc 0000000000026974  libprofile.so (void std::__1::__tree_balance_after_insert<std::__1::__tree_node_base<void*>*>(std::__1::__tree_node_base<void*>*)",
        "#02 pc 000000000001e57f  libprofile.so (art::ProfileCompilationInfo::DexFileData::FindOrAddHotMethod(unsigned short)+94)",
        "#06 pc 0000000000272bff  libart.so (art::ProfileSaver::ProcessProfilingInfo(bool, bool, unsigned short*)+1306)",
        "#09 pc 0000000000094b2f  libc.so (__pthread_start(void*)+40)",
    )

    private val scudo789 = listOf(
        "Signal 6 (SIGABRT), code -1 (SI_QUEUE)",
        "Abort: Scudo ERROR: corrupted chunk header at address 0xb14d6a90",
        "Thread: ReferenceQueueD",
        "#00 pc 000000000004a5f6  libc.so (abort+138)",
        "#03 pc 000000000003d561  libc.so (scudo::reportHeaderCorruption(void*)+36)",
        "#06 pc 00000000000e173d  libicuuc.so (ucnv_close_72+92)",
        "#08 pc 0000000000038e7f  boot-core-libart.oat (libcore.util.NativeAllocationRegistry\$CleanerThunk.run+78)",
        "#11 pc 00000000000245a1  boot-core-libart.oat (java.lang.Daemons\$ReferenceQueueDaemon.runInternal+576)",
    )

    private val conversion797 = listOf(
        "Signal 6 (SIGABRT), code -1 (SI_QUEUE)",
        "Abort: Primitive char conversion on invalid type 20844",
        "Thread: HeapTaskDaemon",
        "#00 pc 000000000004a5f6  libc.so (abort+138)",
        "#04 pc 0000000000140d85  libart.so (art::Primitive::Descriptor(art::Primitive::Type)+128)",
        "#08 pc 00000000001a7455  libart.so (art::gc::collector::ConcurrentCopying::AddLiveBytesAndScanRef(art::mirror::Object*)+136)",
        "#18 pc 000000000002432d  boot-core-libart.oat (java.lang.Daemons\$HeapTaskDaemon.runInternal+188)",
    )

    private val heapTask819 = listOf(
        "Signal 11 (SIGSEGV), code 1 (SEGV_MAPERR)",
        "Thread: HeapTaskDaemon",
        "#00 pc 00000000001a740a  libart.so (art::gc::collector::ConcurrentCopying::AddLiveBytesAndScanRef(art::mirror::Object*)+62)",
        "#05 pc 00000000001e90c1  libart.so (art::gc::Heap::CollectGarbageInternal(art::gc::collector::GcType, art::gc::GcCause, bool, unsigned int)+2472)",
        "#10 pc 000000000002432d  boot-core-libart.oat (java.lang.Daemons\$HeapTaskDaemon.runInternal+188)",
    )

    private val ffmpeg822 = listOf(
        "Signal 11 (SIGSEGV), code 1 (SEGV_MAPERR)",
        "Thread: ExoPlayer:Simpl",
        "#00 pc 000000000013c7c0  libffmpegJNI.so (ff_mlp_filter_channel_arm+13660)",
    )

    @Test
    fun theFourCrashesInsideAndroidsRuntimeGetTheNotice() {
        assertTrue(ExitRules.boxRuntimeCrash(profileSaver757, nativeCrashes = 3, ownLibraries = own))
        assertTrue(ExitRules.boxRuntimeCrash(scudo789, nativeCrashes = 4, ownLibraries = own))
        assertTrue(ExitRules.boxRuntimeCrash(conversion797, nativeCrashes = 5, ownLibraries = own))
        assertTrue(ExitRules.boxRuntimeCrash(heapTask819, nativeCrashes = 6, ownLibraries = own))
    }

    @Test
    fun aCrashInArcsOwnLibraryGetsNoNotice() {
        assertFalse(ExitRules.boxRuntimeCrash(ffmpeg822, nativeCrashes = 6, ownLibraries = own))
        val runtimeThreadThroughArc = heapTask819 + "#11 pc 0000000000001234  libmpv.so (mpv_render+4)"
        assertFalse(ExitRules.boxRuntimeCrash(runtimeThreadThroughArc, nativeCrashes = 6, ownLibraries = own))
        val arcJava = scudo789 + "#12 pc 0000000000005678  base.odex (com.nuvio.tv.core.player.Something.run+10)"
        assertFalse(ExitRules.boxRuntimeCrash(arcJava, nativeCrashes = 6, ownLibraries = own))
    }

    @Test
    fun twoCrashesInAWeekAreNotEnough() {
        assertFalse(ExitRules.boxRuntimeCrash(heapTask819, nativeCrashes = 2, ownLibraries = own))
        assertFalse(ExitRules.boxRuntimeCrash(profileSaver757, nativeCrashes = 2, ownLibraries = own))
    }

    @Test
    fun otherThreadsAndUnknownLibrariesGetNoNotice() {
        val otherThread = listOf("Signal 11 (SIGSEGV), code 1 (SEGV_MAPERR)", "Thread: RenderThread", "#00 pc 01  libhwui.so (draw+1)")
        assertFalse(ExitRules.boxRuntimeCrash(otherThread, nativeCrashes = 6, ownLibraries = own))
        assertFalse(ExitRules.boxRuntimeCrash(heapTask819, nativeCrashes = 6, ownLibraries = emptySet()))
        assertFalse(ExitRules.boxRuntimeCrash(listOf("Thread: HeapTaskDaemon"), nativeCrashes = 6, ownLibraries = own))
        assertEquals("box_runtime_crash", ExitRules.BOX_RUNTIME_CHECK)
    }
}
