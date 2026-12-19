package tv.tingmu.shell.update

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URI
import java.security.MessageDigest
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class UpdateCoordinatorTest {
    @Test fun defaultAndMisconfiguredUpdaterDoNotQueryOrInstall() {
        assertSame(UpdateState.NotConfigured, UpdateCoordinator().check())
        val h = Harness()
        val invalid = listOf(
            config.copy(backendOrigin = URI("http://updates.invalid")),
            config.copy(backendOrigin = URI("https://updates.invalid/?token=offlimits")),
            config.copy(downloadHosts = setOf("*.download.invalid")),
            config.copy(downloadHosts = emptySet()),
            config.copy(maxDownloadBytes = 0)
        )
        for (input in invalid) {
            val host = h.newHost(input)
            assertSame(UpdateState.NotConfigured, host.check())
            assertSame(UpdateState.NotConfigured, host.defer())
            assertSame(UpdateState.NotConfigured, host.download(UpdateCancel()))
            assertSame(UpdateState.NotConfigured, host.confirmInstall(InstallApproval(), true))
            assertSame(UpdateState.NotConfigured, host.systemDidNotInstall(UUID.randomUUID(), true))
            assertSame(UpdateState.NotConfigured, host.verifyAfterRestart())
            assertSame(UpdateState.NotConfigured, host.checkAutomatically(100, false))
        }
        assertTrue(h.queries.isEmpty())
        assertTrue(h.downloads.isEmpty())
        assertEquals(0, h.installs)
        assertEquals(0, h.installedReads)
        assertEquals(0, h.checkpointReads)
        assertEquals(-1L, h.lastDay)
    }

    @Test fun noReleaseIsNotFailureAndRequestOnlyHasApprovedParameters() {
        val h = Harness()
        h.lookup = { ReleaseReply.NoRelease }
        assertSame(UpdateState.Current, h.host.check())
        assertEquals("https://updates.invalid/api/v1/tv/releases/latest?" +
            "packageName=tv.tingmu.offline&channel=stable&versionCode=1&sdk=32", h.queries.single().toString())
        h.lookup = { ReleaseReply.Failed }
        assertEquals(UpdateState.Failed(UpdateError.CHECK), h.host.check())
        h.lookup = { ReleaseReply.Found(release) }
        assertTrue(h.host.check() is UpdateState.Offered)
    }

    @Test fun metadataMustMatchAppChannelVersionSdkSafeTargetSizeAndHash() {
        val h = Harness()
        val invalid = listOf(
            release.copy(packageName = "com.other.app"), release.copy(channel = "beta"),
            release.copy(versionCode = 1), release.copy(versionCode = 0),
            release.copy(apkUrl = URI("https://cdn.download.invalid.evil.invalid/p.apk")),
            release.copy(apkUrl = URI("https://download.invalid:444/p.apk")),
            release.copy(apkUrl = URI("https://person@download.invalid/p.apk")),
            release.copy(apkUrl = URI("file:///p.apk")), release.copy(sizeBytes = 0),
            release.copy(sizeBytes = config.maxDownloadBytes + 1), release.copy(sha256 = "00"),
            release.copy(versionName = " "), release.copy(notes = "a".repeat(4097))
        )
        for (candidate in invalid) {
            h.lookup = { ReleaseReply.Found(candidate) }
            assertEquals(UpdateState.Failed(UpdateError.RESPONSE), h.host.check())
            h.host.download(UpdateCancel())
        }
        h.lookup = { ReleaseReply.Found(release.copy(minSdk = 33)) }
        assertEquals(UpdateState.Failed(UpdateError.INCOMPATIBLE), h.host.check())
        assertTrue(h.downloads.isEmpty())
    }

    @Test fun metadataRedirectsRecheckEveryDestinationAndStopAtAReasonableLimit() {
        val h = Harness()
        h.lookup = { if (it.path.startsWith("/api/")) ReleaseReply.Redirect(URI("/alternate"))
                     else ReleaseReply.Redirect(URI("//download.invalid/unrelated")) }
        assertEquals(UpdateState.Failed(UpdateError.CHECK), h.host.check())
        assertEquals(listOf("updates.invalid", "updates.invalid"), h.queries.map(URI::getHost))
        h.queries.clear()
        h.lookup = { ReleaseReply.Redirect(URI("/loop")) }
        assertEquals(UpdateState.Failed(UpdateError.CHECK), h.host.check())
        assertEquals(6, h.queries.size)
    }

    @Test fun dailyAutoCheckAcrossRestartsIsAtMostOnceAndBusyNoticeRemainsHidden() {
        val h = Harness()
        h.host.checkAutomatically(100, playbackOrScanActive = true)
        assertTrue(h.queries.isEmpty())
        assertTrue(h.host.checkAutomatically(100, playbackOrScanActive = false) is UpdateState.Offered)
        // Plain text, even when it looks like markup. Busy UI receives no new notice.
        assertEquals("<b>发行说明</b>", h.host.notice(false)?.notes)
        assertNull(h.host.notice(true))
        val laterProcess = h.newHost()
        laterProcess.checkAutomatically(100, false)
        laterProcess.checkAutomatically(99, false)
        assertEquals(1, h.queries.size)
        laterProcess.checkAutomatically(101, false)
        assertEquals(2, h.queries.size)
        assertSame(UpdateState.Deferred, laterProcess.defer())
        laterProcess.download(UpdateCancel())
        assertTrue(h.downloads.isEmpty())
    }

    @Test fun downloadRechecksEveryHopAndNeverRequestsDisallowedTarget() {
        val h = Harness()
        h.host.check()
        h.binary = { url, _ -> when (url.host) {
            "download.invalid" -> DownloadReply.Redirect(URI("https://mirror.invalid/next.apk"))
            else -> DownloadReply.Redirect(URI("https://mirror.invalid.evil.invalid/package.apk"))
        } }
        assertEquals(UpdateState.Failed(UpdateError.DOWNLOAD), h.host.download(UpdateCancel()))
        assertEquals(listOf("download.invalid", "mirror.invalid"), h.downloads.map(URI::getHost))
        assertTrue(h.stages.isEmpty())
        assertEquals(0, h.installs)
        // Retry with a fully permitted chain and the same checked target.
        h.binary = { url, _ -> if (url.host == "download.invalid")
            DownloadReply.Redirect(URI("https://mirror.invalid/next.apk")) else DownloadReply.Body(bytes.inputStream()) }
        assertTrue(h.host.download(UpdateCancel()) is UpdateState.AwaitUser)
    }

    @Test fun cancellationDuringReadClosesAndDiscardsWithoutInspectingOrInstalling() {
        val h = Harness()
        h.host.check()
        val cancel = UpdateCancel()
        var streamClosed = false
        h.binary = { _, token -> DownloadReply.Body(object : ByteArrayInputStream(bytes) {
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                return super.read(b, off, len).also { token.cancel() }
            }
            override fun close() { streamClosed = true }
        }) }
        assertSame(UpdateState.Cancelled, h.host.download(cancel))
        assertTrue(streamClosed)
        assertTrue(h.stages.single().discarded)
        assertEquals(0, h.inspections)
        assertEquals(0, h.installs)
    }

    @Test fun invalidLengthAndDigestCannotReachArchiveInspectorOrInstallation() {
        for (content in listOf(bytes + 9.toByte(), bytes.dropLast(1).toByteArray(),
            bytes.map { (it + 1).toByte() }.toByteArray())) {
            val h = Harness()
            h.binary = { _, _ -> DownloadReply.Body(content.inputStream()) }
            h.host.check()
            assertTrue(h.host.download(UpdateCancel()) is UpdateState.Failed)
            assertTrue(h.stages.single().discarded)
            assertTrue(h.stages.single().written <= release.sizeBytes)
            assertEquals(0, h.inspections)
            assertEquals(0, h.installs)
        }
    }

    @Test fun alteredSealedBytesFailEvenAfterTheNetworkStreamMatched() {
        val h = Harness()
        h.corruptStaging = true
        h.host.check()
        assertEquals(UpdateState.Failed(UpdateError.VERIFY), h.host.download(UpdateCancel()))
        assertTrue(h.stages.single().file!!.discarded)
        assertEquals(0, h.inspections)
        assertEquals(0, h.installs)
    }

    @Test fun incompleteDiskWriteIsCleanedAndCanBeRetried() {
        val h = Harness()
        h.failWrite = true
        h.host.check()
        assertEquals(UpdateState.Failed(UpdateError.DOWNLOAD), h.host.download(UpdateCancel()))
        assertTrue(h.stages.single().discarded)
        h.failWrite = false
        assertTrue(h.host.download(UpdateCancel()) is UpdateState.AwaitUser)
    }

    @Test fun digestAloneNeverSubstitutesForApkSignaturePackageVersionOrSdk() {
        val wrong = listOf(null, archive.copy(packageName = "com.other.app"), archive.copy(versionCode = 3),
            archive.copy(minSdk = 22), archive.copy(signerSha256 = setOf("B".repeat(64))),
            archive.copy(signerSha256 = signer + "b".repeat(64)))
        for (actual in wrong) {
            val h = Harness()
            h.apk = actual
            h.host.check()
            assertEquals(UpdateState.Failed(UpdateError.VERIFY), h.host.download(UpdateCancel()))
            assertTrue(h.stages.single().file!!.discarded)
            assertEquals(0, h.installs)
        }
    }

    @Test fun verifiedBytesNeedExplicitConfirmationAndRecheckCurrentInstallation() {
        val h = Harness()
        h.prepare()
        assertEquals(0, h.installs)
        assertSame(UpdateState.Cancelled, h.host.confirmInstall(h.approval(), false))
        assertTrue(h.stages.single().file!!.discarded)
        h.prepare()
        h.installed = app.copy(versionCode = 3)
        assertEquals(UpdateState.Failed(UpdateError.CHANGED), h.host.confirmInstall(h.approval(), true))
        assertTrue(h.stages.last().file!!.discarded)
        assertEquals(0, h.installs)
        assertNull(h.marker)
    }

    @Test fun systemRejectionOrCancellationDoesNotLeaveCheckpointOrReopenPrompt() {
        for (decision in listOf(SystemOutcome.CANCELLED, SystemOutcome.FAILED)) {
            val h = Harness()
            h.outcome = decision
            h.prepare()
            val expected = if (decision == SystemOutcome.CANCELLED) UpdateState.Cancelled
                else UpdateState.Failed(UpdateError.SYSTEM)
            val approval = h.approval()
            assertEquals(expected, h.host.confirmInstall(approval, true))
            assertEquals(expected, h.host.confirmInstall(approval, true))
            assertEquals(1, h.installs)
            assertNull(h.marker)
            assertTrue(h.stages.single().file!!.discarded)
        }
    }

    @Test fun delayedSystemOutcomeMustMatchTheCurrentOpaqueRequest() {
        val h = Harness()
        h.prepare()
        assertSame(UpdateState.AwaitRestart, h.host.confirmInstall(h.approval(), true))
        val expected = h.marker!!.requestId
        assertSame(UpdateState.AwaitRestart, h.host.systemDidNotInstall(UUID.randomUUID(), true))
        assertEquals(expected, h.marker!!.requestId)
        assertSame(UpdateState.Cancelled, h.host.systemDidNotInstall(expected, true))
        assertNull(h.marker)
        assertEquals(1, h.installs)
    }

    @Test fun onlyActualInstalledVersionAndSignerAfterRestartCanEstablishSuccess() {
        val h = Harness()
        h.prepare()
        assertSame(UpdateState.AwaitRestart, h.host.confirmInstall(h.approval(), true))
        assertTrue(h.stages.single().file!!.discarded)
        assertNotNull(h.marker)
        h.installed = app.copy(versionCode = 2)
        val restarted = h.newHost()
        assertEquals(UpdateState.Updated(2), restarted.verifyAfterRestart())
        assertNull(h.marker)
        assertEquals(1, h.installs)
        assertSame(UpdateState.Idle, h.newHost().verifyAfterRestart())
    }

    @Test fun otherAndWrongSignerInstallsAreNotSuccessAndDoNotDiscardUnresolvedMarker() {
        for (seen in listOf(app.copy(versionCode = 3),
            app.copy(versionCode = 2, signerSha256 = setOf("b".repeat(64))),
            app.copy(packageName = "com.other.app", versionCode = 2))) {
            val h = Harness()
            h.prepare()
            h.host.confirmInstall(h.approval(), true)
            h.installed = seen
            val restarted = h.newHost()
            assertEquals(UpdateState.Failed(UpdateError.RESTART), restarted.verifyAfterRestart())
            assertEquals(1, h.installs)
            val marker = h.marker!!
            assertSame(UpdateState.AwaitRestart, restarted.check())
            assertEquals(marker, h.marker)
            assertEquals(UpdateState.Failed(UpdateError.SYSTEM), restarted.systemDidNotInstall(marker.requestId, false))
            assertNull(h.marker)
        }
    }

    @Test fun checkpointFailureStopsBeforeSystemHandoffAndCleanupFailurePoisonsStaging() {
        val h = Harness()
        h.prepare()
        h.failSave = true
        assertEquals(UpdateState.Failed(UpdateError.SYSTEM), h.host.confirmInstall(h.approval(), true))
        assertEquals(0, h.installs)
        assertTrue(h.stages.single().file!!.discarded)
        val other = Harness()
        other.failWrite = true
        other.failDiscard = true
        other.host.check()
        assertEquals(UpdateState.Failed(UpdateError.CLEANUP), other.host.download(UpdateCancel()))
        assertEquals(UpdateState.Failed(UpdateError.CLEANUP), other.host.download(UpdateCancel()))
        assertEquals(1, other.stages.size)
        assertEquals(0, other.installs)
    }

    @Test fun settingsActionsNeverOfferInstallationBeforeVerifiedAndNeverDefaultToIt() {
        val h = Harness()
        assertEquals(listOf(UpdateAction.BACK), updatePanel(UpdateState.NotConfigured, UpdateBusy.DOWNLOADING).actions)
        val offered = updatePanel(h.host.check())
        assertEquals(listOf(UpdateAction.LATER, UpdateAction.DOWNLOAD, UpdateAction.BACK), offered.actions)
        assertTrue(offered.detail.contains(release.notes))
        val busy = updatePanel(h.host.state, UpdateBusy.DOWNLOADING)
        assertEquals(listOf(UpdateAction.CANCEL, UpdateAction.BACK), busy.actions)
        val verified = updatePanel(h.host.download(UpdateCancel()))
        assertEquals(listOf(UpdateAction.CANCEL, UpdateAction.CONFIRM, UpdateAction.BACK), verified.actions)
        assertSame(h.approval(), verified.request(UpdateAction.CANCEL).approval)
        assertSame(h.approval(), verified.request(UpdateAction.CONFIRM).approval)
        assertNull(busy.request(UpdateAction.CANCEL).approval)
        val waiting = updatePanel(h.host.confirmInstall(h.approval(), true))
        assertEquals(listOf(UpdateAction.BACK), waiting.actions)
        assertFalse(waiting.status.contains("完成"))
        assertEquals(listOf(UpdateAction.BACK), updatePanel(UpdateState.Failed(UpdateError.CLEANUP)).actions)
    }

    @Test fun aDelayedConfirmOrCancelNeverActsOnAnotherEvenIdenticalVerifiedStage() {
        val h = Harness()
        h.prepare()
        val first = updatePanel(h.host.state)
        val firstStage = h.stages.single().file!!
        h.prepare()
        val second = h.host.state as UpdateState.AwaitUser
        val secondStage = h.stages.last().file!!
        assertEquals(first.detail, updatePanel(second).detail)
        val readsBefore = h.checkpointReads to h.installedReads
        assertSame(second, h.host.confirmInstall(first.request(UpdateAction.CONFIRM).approval!!, true))
        assertSame(second, h.host.confirmInstall(first.request(UpdateAction.CANCEL).approval!!, false))
        assertSame(second, h.host.defer()) // An unbound Back/later action cannot touch the package.
        assertEquals(readsBefore, h.checkpointReads to h.installedReads)
        assertTrue(firstStage.discarded)
        assertFalse(secondStage.discarded)
        assertEquals(0, h.installs)
        assertSame(UpdateState.AwaitRestart, h.host.confirmInstall(second.approval, true))
        assertSame(UpdateState.AwaitRestart, h.host.confirmInstall(second.approval, true))
        assertEquals(1, h.installs)
        assertTrue(secondStage.discarded)
    }

    @Test fun failedCheckpointReadsRetireVerifiedStageOnEveryPreflightPath() {
        val retire = listOf<(UpdateCoordinator) -> UpdateState>(
            { it.check() }, { it.download(UpdateCancel()) }, { it.verifyAfterRestart() }
        )
        for (action in retire) {
            val h = Harness()
            h.prepare()
            val staged = h.stages.single().file!!
            val approval = h.approval()
            h.failRead = true
            val failed = action(h.host)
            assertTrue(failed is UpdateState.Failed)
            assertTrue(staged.discarded)
            h.failRead = false
            assertEquals(failed, h.host.confirmInstall(approval, true))
            assertEquals(failed, h.host.download(UpdateCancel()))
            assertEquals(1, h.stages.size)
            assertEquals(0, h.installs)
        }
    }

    @Test fun failureToDiscardAnUnreachableStageLatchesCleanup() {
        val h = Harness()
        h.prepare()
        h.stages.single().file!!.failDiscard = true
        h.failRead = true
        assertEquals(UpdateState.Failed(UpdateError.CLEANUP), h.host.check())
        h.failRead = false
        assertEquals(UpdateState.Failed(UpdateError.CLEANUP), h.host.check())
        assertEquals(1, h.queries.size)
        assertEquals(0, h.installs)
    }

    @Test fun oldInstalledVersionKeepsHandoffMarkerUntilVerifiedTerminalOutcome() {
        val h = Harness()
        h.prepare()
        assertSame(UpdateState.AwaitRestart, h.host.confirmInstall(h.approval(), true))
        val marker = checkNotNull(h.marker)
        val restarted = h.newHost()
        assertSame(UpdateState.AwaitRestart, restarted.verifyAfterRestart())
        assertSame(UpdateState.AwaitRestart, restarted.verifyAfterRestart())
        assertSame(UpdateState.AwaitRestart, restarted.check())
        assertEquals(marker, h.marker)
        assertSame(UpdateState.Cancelled, restarted.systemDidNotInstall(marker.requestId, true))
        assertNull(h.marker)
        assertEquals(1, h.installs)
    }

    @Test fun terminalResultWithMatchingIdSurvivesTransientVersionReadFailure() {
        val h = Harness()
        h.prepare()
        assertSame(UpdateState.AwaitRestart, h.host.confirmInstall(h.approval(), true))
        val marker = checkNotNull(h.marker)
        val restarted = h.newHost()
        h.installed = null
        assertEquals(UpdateState.Failed(UpdateError.RESTART), restarted.verifyAfterRestart())
        assertEquals(marker, h.marker)
        assertSame(UpdateState.Cancelled, restarted.systemDidNotInstall(marker.requestId, true))
        assertNull(h.marker)
    }

    @Test fun unknownSystemHandoffDoesNotPermitDuplicateInstallation() {
        val h = Harness()
        h.throwOnHandoff = true
        h.prepare()
        assertSame(UpdateState.AwaitRestart, h.host.confirmInstall(h.approval(), true))
        assertTrue(h.stages.single().file!!.discarded)
        val marker = checkNotNull(h.marker)
        val restarted = h.newHost()
        assertSame(UpdateState.AwaitRestart, restarted.verifyAfterRestart())
        assertSame(UpdateState.AwaitRestart, restarted.download(UpdateCancel()))
        assertEquals(marker, h.marker)
        assertEquals(1, h.installs)
        h.installed = app.copy(versionCode = 2)
        assertEquals(UpdateState.Updated(2), restarted.verifyAfterRestart())
        assertNull(h.marker)
    }

    private class FakeFile(val bytes: ByteArray) : SealedUpdate {
        var discarded = false
        var failDiscard = false
        override fun openStream() = bytes.inputStream()
        override fun discard() {
            if (failDiscard) throw IOException("test")
            discarded = true
        }
    }
    private class FakeStage(private val failWrite: Boolean, private val failDiscard: Boolean,
                            private val corruptStaging: Boolean) : StagedDownload {
        private val data = ByteArrayOutputStream()
        var discarded = false
        var file: FakeFile? = null
        val written get() = data.size().toLong()
        override fun write(buffer: ByteArray, count: Int) {
            if (failWrite) throw IOException("test")
            data.write(buffer, 0, count)
        }
        override fun seal() = FakeFile(data.toByteArray().also {
            if (corruptStaging && it.isNotEmpty()) it[0] = 0
        }).also { file = it }
        override fun discard() {
            if (failDiscard) throw IOException("test")
            discarded = true
        }
    }

    private class Harness {
        val queries = mutableListOf<URI>()
        val downloads = mutableListOf<URI>()
        val stages = mutableListOf<FakeStage>()
        var installed: InstalledApp? = app
        var apk: VerifiedArchive? = archive
        var lookup: (URI) -> ReleaseReply = { ReleaseReply.Found(release) }
        var binary: (URI, UpdateCancel) -> DownloadReply = { _, _ -> DownloadReply.Body(bytes.inputStream()) }
        var marker: PendingUpgrade? = null
        var installs = 0
        var inspections = 0
        var outcome = SystemOutcome.HANDED_OFF
        var failWrite = false
        var failDiscard = false
        var failSave = false
        var failRead = false
        var installedReads = 0
        var checkpointReads = 0
        var throwOnHandoff = false
        var corruptStaging = false
        var lastDay = -1L
        private val ports = UpdatePorts(
            InstalledAppReader { installedReads++; installed },
            ReleaseQuery { queries += it; lookup(it) },
            UpdateDownload { url, token -> downloads += url; binary(url, token) },
            UpdateStaging { FakeStage(failWrite, failDiscard, corruptStaging).also { stages += it } },
            ArchiveVerification {
                check((it as FakeFile).bytes.contentEquals(bytes))
                inspections++
                apk
            },
            SystemInstallConfirmation { file, id ->
                check((file as FakeFile).bytes.contentEquals(bytes) && !file.discarded)
                check(marker?.requestId == id)
                installs++
                if (throwOnHandoff) throw IOException("unknown handoff result")
                outcome
            },
            object : UpgradeCheckpoint {
                override fun read(): PendingUpgrade? {
                    checkpointReads++
                    if (failRead) throw IOException("test")
                    return marker
                }
                override fun save(value: PendingUpgrade) {
                    if (failSave) throw IOException("test")
                    marker = value
                }
                override fun clear() { marker = null }
            },
            DailyCheckBudget { day -> if (day <= lastDay) false else { lastDay = day; true } }
        )
        val host = newHost()
        fun newHost(c: UpdateConfig = config) = UpdateCoordinator(c, ports)
        fun approval() = (host.state as UpdateState.AwaitUser).approval
        fun prepare() {
            check(host.check() is UpdateState.Offered)
            check(host.download(UpdateCancel()) is UpdateState.AwaitUser)
        }
    }

    private companion object {
        val bytes = byteArrayOf(1, 2, 3, 4, 5) // Not an APK.
        val signer = setOf("a".repeat(64)) // Not an actual signer.
        val config = UpdateConfig(URI("https://updates.invalid"), setOf("download.invalid", "mirror.invalid"), 1024)
        val app = InstalledApp("tv.tingmu.offline", 1, 32, signer)
        val release = Release(app.packageName, "stable", 2, "2.0", "<b>发行说明</b>", 23,
            URI("https://download.invalid/update.apk"), bytes.size.toLong(),
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {
                (it.toInt() and 255).toString(16).padStart(2, '0')
            })
        val archive = VerifiedArchive(app.packageName, 2, 23, signer)
    }
}
