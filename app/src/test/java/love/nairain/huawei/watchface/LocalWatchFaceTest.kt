package love.nairain.huawei.watchface

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import love.nairain.huawei.config.SettingsCatalog
import love.nairain.huawei.config.SettingsKeys
import love.nairain.huawei.hook.resolver.LocalWatchFaceTargets
import love.nairain.huawei.scan.ScanProtocol
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalWatchFaceTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun originalIdCanBeReusedForAnExplicitUpdateAndSurvivesRestart() {
        val directory = temporary.newFolder()
        val first = LocalFaceIds(directory)
        assertEquals("2185558133", first.retainOriginal("2185558133"))
        assertEquals("2185558133", first.retainOriginal("2185558133"))
        assertTrue(LocalFaceIds(directory).legacyIds().contains("2185558133"))
        assertThrows(IllegalArgumentException::class.java) { first.retainOriginal("../2185558133") }
        val versions = ArrayDeque(listOf("2.1.3", "2.1.4", "2.1.5"))
        assertEquals("2.1.5", LocalInstallIdentity.version("2.1.3", setOf("2.1.4")) { versions.removeFirst() })
    }

    @Test fun exportedVersionIsPreservedForNativeSignatureAndCannotReuseRetiredCallbacks() {
        assertEquals("2.4.2", LocalInstallIdentity.version("2.4.2", emptySet(), "2.4.2") {
            error("An exported original version must not be replaced by a random version")
        })
        assertThrows(IllegalStateException::class.java) {
            LocalInstallIdentity.version(null, setOf("2.4.2"), "2.4.2") { "8.2.3" }
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalInstallIdentity.version(null, emptySet(), "../invalid") { "8.2.3" }
        }
    }

    @Test fun newIdsAvoidDeviceAndPreviouslyReservedIdentitiesAcrossRestarts() {
        val directory = temporary.newFolder()
        File(directory, "100000001.reserved").writeText("reserved")
        val values = ArrayDeque(listOf(100000001, 100000002, 100000003))
        assertEquals("100000003", LocalFaceIds(directory).reserve(setOf("100000002")) { values.removeFirst() })
        val restarted = ArrayDeque(listOf(100000003, 100000004))
        assertEquals("100000004", LocalFaceIds(directory).reserve(emptySet()) { restarted.removeFirst() })
        assertEquals("reserved", File(directory, "100000001.reserved").readText())
    }

    @Test fun localIdsExcludeMemberMarkersAndTheirPreviouslyReservedAliases() {
        val directory = temporary.newFolder()
        File(directory, "600000001.reserved").writeText("reserved")
        val values = ArrayDeque(listOf(100000001, 100000002, 499999999))
        assertEquals("499999999", LocalFaceIds(directory).reserve(setOf("600000002")) { values.removeFirst() })
        for (value in listOf(500000000, 600000001, 889491697, 999999999)) {
            val existed = File(directory, "$value.reserved").exists()
            assertThrows(IllegalArgumentException::class.java) { LocalFaceIds(directory).reserve(emptySet()) { value } }
            assertEquals(existed, File(directory, "$value.reserved").exists())
        }
    }

    @Test fun legacyIdentityRecordsAreReadWithoutAllocatingOrChangingFiles() {
        val directory = temporary.newFolder()
        File(directory, "600000001.reserved").writeText("reserved\n")
        File(directory, "100000002.reserved").writeText("reserved\n")
        File(directory, "invalid.reserved").writeText("invalid")
        assertEquals(setOf("600000001", "100000002"), LocalFaceIds(directory).legacyIds())
        assertEquals(3, directory.listFiles()!!.size)
        assertEquals("reserved\n", File(directory, "600000001.reserved").readText())
        assertTrue(LocalFaceIds(File(directory, "absent")).legacyIds().isEmpty())
        assertFalse(File(directory, "absent").exists())
    }

    @Test fun nativeSlotUsesFreshVersionInsteadOfCurrentOrRetiredIdentity() {
        val sequence = ArrayDeque(listOf("3.7.2", "4.8.3", "5.9.4"))
        assertEquals("5.9.4", LocalInstallIdentity.version("3.7.2", setOf("4.8.3")) { sequence.removeFirst() })
        assertEquals("000000001", LocalInstallIdentity.ID)
    }

    @Test fun invalidOrRepeatedNativeVersionsCannotReuseAnInstallationIdentity() {
        assertThrows(IllegalArgumentException::class.java) { LocalInstallIdentity.version(null, emptySet()) { "invalid" } }
        assertThrows(IllegalStateException::class.java) { LocalInstallIdentity.version("3.7.2", emptySet()) { "3.7.2" } }
        assertThrows(IllegalStateException::class.java) { LocalInstallIdentity.version(null, setOf("3.7.2")) { "3.7.2" } }
    }

    @Test fun packageExtractsDescriptionAndPayloadWithoutChangingSource() {
        val archive = archive()
        val original = archive.readBytes()
        val output = File(temporary.root, "unpacked")
        assertEquals(HwtArchive.Description("2.0.1", "HWHD09"), HwtArchive.extract(archive, output))
        assertArrayEquals(byteArrayOf(1, 2, 3), File(output, HwtArchive.PAYLOAD).readBytes())
        assertArrayEquals(original, archive.readBytes())
    }

    @Test fun traversalIsRejectedWithoutWritingOutside() {
        val archive = archive(extra = "../escaped")
        assertThrows(IllegalArgumentException::class.java) { HwtArchive.extract(archive, File(temporary.root, "out")) }
        assertFalse(File(temporary.root, "escaped").exists())
    }

    @Test fun windowsAndAbsolutePathsAreRejected() {
        listOf("C:/bad", "dir\\bad", "/absolute", "a/./bad").forEachIndexed { index, name ->
            assertThrows(IllegalArgumentException::class.java) {
                HwtArchive.extract(archive(extra = name), File(temporary.root, "out$index"))
            }
        }
    }

    @Test fun entitiesAreRejected() {
        val xml = "<!DOCTYPE x [<!ENTITY e SYSTEM 'file:///unused'>]><x><version>&e;</version><screen>HWHD09</screen></x>"
        assertThrows(org.xml.sax.SAXException::class.java) {
            HwtArchive.extract(archive(xml), File(temporary.root, "out"))
        }
    }

    @Test fun missingPayloadAndDuplicateMetadataAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            HwtArchive.extract(archive(includePayload = false), File(temporary.root, "out1"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            HwtArchive.extract(archive("<x><version>2.0</version><version>2.0</version><screen>HWHD09</screen></x>"), File(temporary.root, "out2"))
        }
    }

    @Test fun utf16DescriptionIsSupportedWithoutEnablingDtd() {
        val archive = temporary.newFile()
        ZipOutputStream(archive.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("description.xml"))
            zip.write("<x><version>2.0</version><screen>HWHD09</screen></x>".toByteArray(Charsets.UTF_16))
            zip.closeEntry()
            zip.putNextEntry(ZipEntry(HwtArchive.PAYLOAD)); zip.write(byteArrayOf(1)); zip.closeEntry()
        }
        assertEquals("HWHD09", HwtArchive.extract(archive, File(temporary.root, "out")).screen)
    }

    @Test fun nestedZipIsCheckedBeforeHostDecoder() {
        val nested = java.io.ByteArrayOutputStream().also { bytes ->
            ZipOutputStream(bytes).use { zip ->
                zip.putNextEntry(ZipEntry("watchface.bin")); zip.write(byteArrayOf(4, 5)); zip.closeEntry()
            }
        }.toByteArray()
        val archive = temporary.newFile()
        ZipOutputStream(archive.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("description.xml"))
            zip.write("<x><version>2.0</version><screen>HWHD09</screen></x>".toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry(HwtArchive.PAYLOAD)); zip.write(nested); zip.closeEntry()
        }
        assertEquals("2.0", HwtArchive.extract(archive, File(temporary.root, "out")).version)
    }

    @Test fun emptyAndOversizedStreamsFail() {
        assertThrows(IllegalArgumentException::class.java) {
            HwtArchive.copy(byteArrayOf().inputStream(), temporary.newFile())
        }
        assertThrows(IllegalArgumentException::class.java) {
            HwtArchive.copy(ByteArray(9).inputStream(), temporary.newFile(), 8)
        }
    }

    @Test fun cleanupIsLimitedToOwnedJobs() {
        val root = temporary.newFolder()
        val job = File(root, "job-example").apply { mkdirs() }
        File(job, "payload").writeText("example")
        HwtArchive.clean(root, job)
        assertFalse(job.exists())
        val ids = File(root, "ids").apply { mkdirs() }
        assertThrows(IllegalArgumentException::class.java) { HwtArchive.clean(root, ids) }
        assertTrue(ids.exists())
    }

    @Test fun compatibilityMatchesHostMajorAndMinorRules() {
        assertTrue(HwtArchive.compatible("2.0.1", "2.1.0"))
        assertFalse(HwtArchive.compatible("2.2.0", "2.1.0"))
        assertFalse(HwtArchive.compatible("3.0.0", "2.1.0"))
        assertFalse(HwtArchive.compatible("bad", "2.1"))
        assertFalse(HwtArchive.compatible("2.-1", "2.1"))
    }

    @Test fun transferAndStaleCallbacksCannotClaimSuccess() {
        val state = LocalInstallState("100000001", "1.0.0")
        assertTrue(state.readyToTransfer())
        assertFalse(state.readyToTransfer())
        assertFalse(state.applied())
        assertFalse(state.verify(mapOf(state.id to state.version)))
        assertTrue(state.transferred())
        assertFalse(state.transferred())
        assertTrue(state.applied())
        assertFalse(state.verify(mapOf(state.id to "wrong")))
        assertTrue(state.verify(mapOf(state.id to state.version)))
        assertEquals(LocalInstallState.Phase.SUCCEEDED, state.phase)
        assertFalse(state.fail())
    }

    @Test fun failedSessionCannotResumeOrBecomeSuccessful() {
        val state = LocalInstallState("100000001", "1.0.0")
        state.readyToTransfer()
        assertTrue(state.fail())
        assertFalse(state.transferred())
        assertFalse(state.applied())
        assertFalse(state.verify(mapOf(state.id to state.version)))
        assertFalse(state.fail())
    }

    @Test fun oldApplyCallbackAndQueuedListCannotConfirmNewPhase() {
        val state = LocalInstallState("100000001", "1.0.0")
        val firstApply = state.phase
        state.readyToTransfer()
        state.transferred()
        assertFalse(state.applied(firstApply))
        val oldListPhase = state.phase
        assertTrue(state.applied())
        assertFalse(state.verify(mapOf(state.id to state.version), oldListPhase))
        assertTrue(state.verify(mapOf(state.id to state.version), LocalInstallState.Phase.VERIFYING))
    }

    @Test fun toggleIsOffByDefaultAndIndependentOfLayout() {
        assertFalse(SettingsCatalog.defaults.getValue(SettingsKeys.LOCAL_WATCH_FACE))
        val next = SettingsCatalog.normalizeWrite(SettingsKeys.LOCAL_WATCH_FACE, true, SettingsCatalog.defaults)
        assertTrue(next.getValue(SettingsKeys.LOCAL_WATCH_FACE))
        assertFalse(next.getValue(SettingsKeys.ENABLED))
        assertEquals(98, ScanProtocol.keys.size)
        assertFalse(SettingsKeys.LOCAL_WATCH_FACE in ScanProtocol.keys)
    }


    @Test fun onlyExactEnabledVersionIsAccepted() {
        assertTrue(LocalWatchFaceTargets.accepts("17.0.7.320", 1700007320, true))
        assertFalse(LocalWatchFaceTargets.accepts("17.0.7.320", 1700007320, false))
        assertFalse(LocalWatchFaceTargets.accepts("17.0.7.310", 1700007310, true))
        assertFalse(LocalWatchFaceTargets.accepts("17.0.7.320", 1, true))
        assertTrue(LocalWatchFaceTargets.accepts("17.0.8.300", 1700008300, true))
        assertFalse(LocalWatchFaceTargets.accepts("17.0.8.300", 1700008300, false))
        assertTrue(LocalWatchFaceTargets.accepts("17.0.8.320", 1700008320, true))
        assertFalse(LocalWatchFaceTargets.accepts("17.0.8.320", 1700008320, false))
        assertFalse(LocalWatchFaceTargets.accepts("17.0.8.320", 1700008300, true))
        assertFalse(LocalWatchFaceTargets.accepts("17.0.8.300", 1700008320, true))
        assertFalse(LocalWatchFaceTargets.accepts("17.0.7.320", 1700008300, true))
        assertFalse(LocalWatchFaceTargets.accepts("17.0.8.300", 1700007320, true))
        assertFalse(LocalWatchFaceTargets.accepts("17.0.8.301", 1700008300, true))
        assertFalse(LocalWatchFaceTargets.accepts(null, 1700007320, true))
        assertTrue(LocalWatchFaceTargets.accepts("17.0.11.300", 1700011300, true))
        assertFalse(LocalWatchFaceTargets.accepts("17.0.11.300", 1700011300, false))
        assertFalse(LocalWatchFaceTargets.accepts("17.0.11.300", 1700008320, true))
        assertFalse(LocalWatchFaceTargets.accepts("17.0.8.320", 1700011300, true))
    }

    @Test fun unverifiedVersionCannotSelectNativeContracts() {
        assertThrows(IllegalArgumentException::class.java) {
            LocalWatchFaceTargets.specs("17.0.8.300", 1700007320)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalWatchFaceTargets.specs("17.0.8.301", 1700008300)
        }
    }

    private fun archive(
        xml: String = "<HwTheme><version>2.0.1</version><screen>HWHD09</screen></HwTheme>",
        extra: String? = null,
        includePayload: Boolean = true,
    ): File = temporary.newFile().also { file ->
        ZipOutputStream(file.outputStream()).use { zip ->
            fun entry(name: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry()
            }
            entry("description.xml", xml.toByteArray())
            if (includePayload) entry(HwtArchive.PAYLOAD, byteArrayOf(1, 2, 3))
            if (extra != null) entry(extra, byteArrayOf(1))
        }
    }
}
