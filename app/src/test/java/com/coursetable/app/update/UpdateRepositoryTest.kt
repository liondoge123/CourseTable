package com.coursetable.app.update

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.preferencesOf
import com.coursetable.app.update.UpdateCheckResult.UpdateAvailable
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.*
import org.junit.Test

class UpdateRepositoryTest {
    private val prefs = object : DataStore<Preferences> {
        private val lock = Mutex()
        override val data = MutableStateFlow(emptyPreferences())
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = lock.withLock {
            transform(data.value).also { data.value = it }
        }
    }
    private var now = 123456789L
    private var calls = 0
    private val release = UpdateAvailable("1.9.4", GithubReleaseCheck.RELEASES_URL + "/tag/v1.9.4", "更新说明")
    private var result: UpdateCheckResult = release

    private fun CoroutineScope.repository(current: String = "1.9.3") =
        UpdateRepository(prefs, this, current, { calls++; result }, { now })

    @Test fun freshInstallAndPreviewsStayQuietUntilAStableUpgrade() = runBlocking {
        assertFalse(repository("1.9.2").claimHighlights(installedOverPrevious = false))
        assertFalse(repository("1.9.2").claimHighlights(installedOverPrevious = true))
        assertFalse(repository("1.9.3-preview").claimHighlights(installedOverPrevious = true))
        val repo = repository()
        repo.setFrequency(UpdateFrequency.OFF)
        repo.skip("1.9.3")
        assertTrue(repo.claimHighlights(installedOverPrevious = true))
        assertFalse(repository().claimHighlights(installedOverPrevious = true))
        assertFalse(repository("1.9.2").claimHighlights(installedOverPrevious = true))
        assertFalse(repository().claimHighlights(installedOverPrevious = true))
        assertTrue(repository("1.9.4").claimHighlights(installedOverPrevious = true))
        assertEquals(0, calls)
    }

    @Test fun upgradeFromAnUntrackedVersionIsClaimedOnceEvenWithConcurrentLaunches() = runBlocking {
        val launches = List(3) { async { repository().claimHighlights(installedOverPrevious = true) } }
        assertEquals(1, launches.count { it.await() })
    }

    @Test fun foregroundLimitsAttemptsAcrossRestartsEvenOnFailure() = runBlocking {
        val repo = repository()
        assertEquals(UpdateFrequency.DAILY, repo.state.first().frequency)
        result = UpdateCheckResult.Failed("offline")
        List(5) { repo.onForeground() }.forEach { it.join() }
        now += 86_399_999
        repository().onForeground().join()
        assertEquals(1, calls)
        now++
        result = release
        repository().onForeground().join()
        assertEquals(2, calls)
        assertEquals(release, repo.state.first().available)
        now -= 1000
        result = UpdateCheckResult.Failed("offline")
        repo.onForeground().join()
        assertEquals(3, calls)
        assertEquals(release, repo.state.first().available)
    }

    @Test fun skippedVersionRemainsManuallyAccessibleAndNewerVersionsReappear() = runBlocking {
        val repo = repository()
        repo.onForeground().join()
        repo.skip(release.latestVersion)
        assertEquals(release, repository().check())
        assertNull(repo.state.first().available)
        result = UpdateAvailable("1.9.5", GithubReleaseCheck.RELEASES_URL)
        now += 86_400_000
        repo.onForeground().join()
        assertEquals(result, repo.state.first().available)
        assertNull(repository("1.9.5").state.first().available)
        result = UpdateCheckResult.UpToDate
        repo.check()
        assertNull(repo.state.first().available)
    }

    @Test fun disablingChecksPersistsAndHidesRemindersWithoutBlockingManualChecks() = runBlocking {
        val repo = repository()
        repo.setFrequency(UpdateFrequency.OFF)
        repository().onForeground().join()
        assertEquals(0, calls)
        assertEquals(release, repo.check())
        assertEquals(UpdateState(UpdateFrequency.OFF, null), repo.state.first())
    }

    @Test fun legacySwitchIsRespectedAndWeeklyUsesTheLastAttemptAcrossRestarts() = runBlocking {
        prefs.data.value = preferencesOf(booleanPreferencesKey("enabled") to false)
        val repo = repository()
        assertEquals(UpdateFrequency.OFF, repo.state.first().frequency)
        repo.onForeground().join()
        assertEquals(0, calls)
        repo.setFrequency(UpdateFrequency.DAILY)
        repo.onForeground().join()
        repo.setFrequency(UpdateFrequency.WEEKLY)
        assertEquals(UpdateFrequency.WEEKLY, repository().state.first().frequency)
        now += 7 * 86_400_000L - 1
        repository().onForeground().join()
        assertEquals(1, calls)
        now++
        repository().onForeground().join()
        assertEquals(2, calls)
    }

    @Test fun monthlyUsesLocalCalendarMonthsIncludingLeapDays() = runBlocking {
        fun noon(date: String) = LocalDate.parse(date).atTime(12, 0)
            .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val repo = repository()
        repo.setFrequency(UpdateFrequency.MONTHLY)
        now = noon("2028-01-31")
        repo.onForeground().join()
        now = noon("2028-02-29") - 1
        repository().onForeground().join()
        assertEquals(1, calls)
        now++
        repository().onForeground().join()
        assertEquals(2, calls)
        repo.setFrequency(UpdateFrequency.OFF)
        now = noon("2028-01-01")
        repo.onForeground().join()
        assertEquals(2, calls)
    }

    @Test fun manualTapJoinsPendingAutomaticRequest() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val repo = UpdateRepository(prefs, this, "1.9.3", {
            calls++
            started.complete(Unit)
            finish.await()
            release
        })
        val automatic = repo.onForeground()
        started.await()
        val manual = async(start = CoroutineStart.UNDISPATCHED) { repo.check() }
        finish.complete(Unit)
        assertEquals(release, manual.await())
        automatic.join()
        assertEquals(1, calls)
    }
}
