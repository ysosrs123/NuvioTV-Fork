package com.nuvio.tv.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HeartbeatCluesTest {

    private val maps = sequenceOf(
        "12c00000-32c00000 rw-p 00000000 00:00 0                                  [anon:dalvik-main space (region space)]",
        "70000000-70400000 rw-p 00000000 00:05 1234                               /dev/ashmem/dalvik-zygote space (deleted)",
        "80000000-a0000000 rw-p 00000000 00:00 0                                  [anon:scudo:primary]",
        "a0000000-a8000000 rw-p 00000000 00:00 0                                  [anon:libc_malloc]",
        "b0000000-b0100000 rw-s 00000000 00:01 5678                               /dev/ashmem (deleted)",
        "b0100000-b0200000 rw-s 00000000 00:01 5679                               /memfd:jit-cache (deleted)",
        "b1000000-b1100000 rw-p 00000000 00:00 0                                  [anon:stack_and_tls:31142]",
        "b1100000-b1200000 rw-p 00000000 00:00 0                                  [anon:stack_and_tls:31143]",
        "c0000000-c0800000 r-xp 00000000 103:05 99                                /data/app/~~abc==/com.nuvio.tv.test-xyz==/lib/arm/libffmpegJNI.so",
        "c1000000-c2000000 r--p 00000000 103:05 98                                /data/app/~~abc==/com.nuvio.tv.test-xyz==/base.apk",
        "c3000000-c3400000 rw-s 00000000 00:0c 77                                 /dmabuf:",
        "c4000000-c4100000 r--p 00000000 103:05 50                                /data/user/0/com.nuvio.tv.test/files/Some Film 2026.mkv",
        "c5000000-c5200000 rw-p 00000000 00:00 0 ",
        "not a mapping line"
    )

    @Test
    fun mappings_areSummedByKind_largestFirst() {
        assertEquals(
            "Address space by kind: malloc 640 MB, java 516 MB, code 16 MB, libraries 8 MB, graphics 4 MB, " +
                "shared memory 2 MB (2), stacks 2 MB (2), anonymous 2 MB",
            AddressSpaceKinds.line(maps)
        )
    }

    @Test
    fun summary_carriesNoFileOrLibraryNames() {
        val line = AddressSpaceKinds.line(maps)!!
        assertFalse(line.contains("ffmpeg"))
        assertFalse(line.contains("Film"))
        assertFalse(line.contains("/"))
        assertEquals(line, ReportText.eventLine(line, 300))
    }

    @Test
    fun appFilesAreFiles_andNamelessMappingsAreAnonymous() {
        assertEquals("files", AddressSpaceKinds.kindOf("/data/user/0/com.nuvio.tv.test/files/x.bin"))
        assertEquals("anonymous", AddressSpaceKinds.kindOf(""))
        assertEquals("anonymous", AddressSpaceKinds.kindOf("[heap]"))
        assertEquals("graphics", AddressSpaceKinds.kindOf("/dev/mali0"))
        assertEquals("java", AddressSpaceKinds.kindOf("[anon:dalvik-LinearAlloc]"))
    }

    @Test
    fun deletedFiles_keepTheirKind() {
        assertEquals("libraries", AddressSpaceKinds.kindOf("/data/app/x/lib/arm/libmpv.so (deleted)"))
        assertEquals("code", AddressSpaceKinds.kindOf("/data/app/x/oat/arm/base.vdex (deleted)"))
    }

    @Test
    fun anEarlySnapshotOfALaunchThatDiedBeforeItsScreen_isKept() {
        val early = listOf("time=1", "pid=5", "Written: 10:00:01", "Process up: 3 s", "Start steps: app_create 420 ms")
        assertFalse(RunFront.replaceInPlace(early))
    }

    @Test
    fun nothingReadable_givesNoLine() {
        assertNull(AddressSpaceKinds.line(sequenceOf("garbage", "")))
    }

    @Test
    fun mapsAreReadOnlyNearTheLimit() {
        assertFalse(AddressSpaceKinds.worthReading(usedMb = 2_000L, limitMb = 3_072L))
        assertTrue(AddressSpaceKinds.worthReading(usedMb = 2_304L, limitMb = 3_072L))
        assertTrue(AddressSpaceKinds.worthReading(usedMb = 3_623L, limitMb = 4_096L))
        assertFalse(AddressSpaceKinds.worthReading(usedMb = 3_000L, limitMb = 0L))
    }

    @Test
    fun aRunThatNeverCameToTheFront_isReplacedInPlace() {
        assertTrue(RunFront.replaceInPlace(listOf("time=1", "pid=5", RunFront.line(false))))
        assertFalse(RunFront.replaceInPlace(listOf("time=1", "pid=5", RunFront.line(true))))
    }

    @Test
    fun filesFromBeforeTheLine_orMissing_shiftAsBefore() {
        assertFalse(RunFront.replaceInPlace(listOf("time=1", "pid=5", "Written: 10:00:00")))
        assertFalse(RunFront.replaceInPlace(null))
    }
}
