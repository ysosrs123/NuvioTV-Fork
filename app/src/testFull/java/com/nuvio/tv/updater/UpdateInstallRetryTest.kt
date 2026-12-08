package com.nuvio.tv.updater

import android.content.pm.PackageInstaller
import org.junit.Assert.assertEquals
import org.junit.Test

class UpdateInstallRetryTest {
    @Test fun `failed session with profile is tried again without it`() {
        assertEquals(
            InstallRetry.SESSION_WITHOUT_PROFILE,
            installRetryAfterFailure(PackageInstaller.STATUS_FAILURE, background = false, withDexMetadata = true)
        )
        assertEquals(
            InstallRetry.SESSION_WITHOUT_PROFILE,
            installRetryAfterFailure(PackageInstaller.STATUS_FAILURE_INVALID, background = true, withDexMetadata = true)
        )
    }

    @Test fun `no space goes straight to the installer screen for a started install`() {
        assertEquals(
            InstallRetry.SYSTEM_INSTALLER,
            installRetryAfterFailure(PackageInstaller.STATUS_FAILURE_STORAGE, background = false, withDexMetadata = true)
        )
    }

    @Test fun `no space in the background is not retried`() {
        assertEquals(
            InstallRetry.NONE,
            installRetryAfterFailure(PackageInstaller.STATUS_FAILURE_STORAGE, background = true, withDexMetadata = true)
        )
    }

    @Test fun `session without profile falls back to the installer screen only when started by the user`() {
        assertEquals(
            InstallRetry.SYSTEM_INSTALLER,
            installRetryAfterFailure(PackageInstaller.STATUS_FAILURE, background = false, withDexMetadata = false)
        )
        assertEquals(
            InstallRetry.NONE,
            installRetryAfterFailure(PackageInstaller.STATUS_FAILURE, background = true, withDexMetadata = false)
        )
    }
}
