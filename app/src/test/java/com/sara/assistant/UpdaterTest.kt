package com.sara.assistant

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure-JVM checks of the OTA updater's version comparison and repo-name validation. */
class UpdaterTest {
    @Test fun newerPatchVersion() = assertTrue(Updater.newer("1.0.13", "1.0.12"))
    @Test fun sameVersionIsNotNewer() = assertFalse(Updater.newer("1.0.12", "1.0.12"))
    @Test fun olderVersionIsNotNewer() = assertFalse(Updater.newer("1.0.9", "1.0.10"))
    @Test fun numericNotTextComparison() = assertTrue(Updater.newer("1.0.10", "1.0.9"))
    @Test fun tagPrefixIsIgnored() = assertTrue(Updater.newer("v1.1.0", "1.0.99"))
    @Test fun missingPartsCountAsZero() = assertFalse(Updater.newer("1.0", "1.0.0"))
    @Test fun majorBeatsMinor() = assertTrue(Updater.newer("2", "1.9.9"))

    @Test fun acceptsOwnerSlashRepo() = assertTrue(Updater.validRepo("usmanmaherak47-ship-it/ULTRON-Assistant-App-2"))
    @Test fun rejectsMissingSlash() = assertFalse(Updater.validRepo("ULTRON"))
    @Test fun rejectsExtraPath() = assertFalse(Updater.validRepo("owner/repo/extra"))
    @Test fun rejectsSpaces() = assertFalse(Updater.validRepo("own er/repo"))
    @Test fun rejectsFullUrl() = assertFalse(Updater.validRepo("https://github.com/owner/repo"))
}
