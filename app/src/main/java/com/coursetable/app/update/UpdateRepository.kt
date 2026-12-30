package com.coursetable.app.update

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.coursetable.app.update.UpdateCheckResult.UpdateAvailable
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

// Keep device-specific release data out of course backups and reminder scheduling.
internal val Context.updateStore by preferencesDataStore(name = "release_checks")

internal enum class UpdateFrequency(val key: String, val label: String) {
    OFF("off", "关闭"),
    DAILY("daily", "每天"),
    WEEKLY("weekly", "每周"),
    MONTHLY("monthly", "每月");

    fun isDue(previous: Long?, now: Long): Boolean {
        if (previous == null || previous > now) return this != OFF
        return when (this) {
            OFF -> false
            DAILY -> now - previous >= TimeUnit.DAYS.toMillis(1)
            WEEKLY -> now - previous >= TimeUnit.DAYS.toMillis(7)
            MONTHLY -> {
                val next = Instant.ofEpochMilli(previous).atZone(ZoneId.systemDefault()).plusMonths(1)
                !Instant.ofEpochMilli(now).isBefore(next.toInstant())
            }
        }
    }
}

internal data class UpdateState(val frequency: UpdateFrequency, val available: UpdateAvailable?)

internal class UpdateRepository(
    private val store: DataStore<Preferences>,
    private val scope: CoroutineScope,
    val version: String,
    private val fetch: suspend (String) -> UpdateCheckResult = GithubReleaseCheck::check,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val legacyEnabled = booleanPreferencesKey("enabled")
    private val frequencyKey = stringPreferencesKey("frequency")
    private val lastCheck = longPreferencesKey("last_check")
    private val skipped = stringPreferencesKey("skipped")
    private val latest = stringPreferencesKey("latest")
    private val url = stringPreferencesKey("url")
    private val notes = stringPreferencesKey("notes")
    private val lastOpenedRelease = stringPreferencesKey("last_opened_release")

    /** Record fresh installs too. Older builds have no marker, so use Android's install history once. */
    suspend fun claimHighlights(installedOverPrevious: Boolean): Boolean {
        val current = GithubReleaseCheck.parseVersion(version) ?: return false
        if (current.preRelease) return false
        var show = false
        try {
            store.edit { prefs ->
                val previous = prefs[lastOpenedRelease]?.let(GithubReleaseCheck::parseVersion)
                if (previous != null && previous >= current) return@edit
                prefs[lastOpenedRelease] = version
                show = previous != null || installedOverPrevious
            }
        } catch (_: IOException) {
            return false
        }
        return show
    }

    private fun Preferences.frequency() =
        UpdateFrequency.entries.firstOrNull { it.key == this[frequencyKey] }
            ?: if (this[legacyEnabled] == false) UpdateFrequency.OFF else UpdateFrequency.DAILY

    val state = store.data.map { prefs ->
        val frequency = prefs.frequency()
        val update = prefs[latest]?.takeIf { frequency != UpdateFrequency.OFF && it != prefs[skipped] }?.let {
            GithubReleaseCheck.interpret(version, it, prefs[url], prefs[notes].orEmpty()) as? UpdateAvailable
        }
        UpdateState(frequency, update)
    }.catch {
        if (it !is IOException) throw it
        emit(UpdateState(UpdateFrequency.OFF, null))
    }.distinctUntilChanged()

    fun onForeground() = scope.launch {
        // Reserve the interval before networking, including failed attempts and concurrent starts.
        var due = false
        try {
            store.edit { prefs ->
                val now = clock()
                if (!prefs.frequency().isDue(prefs[lastCheck], now)) return@edit
                prefs[lastCheck] = now
                due = true
            }
        } catch (_: IOException) {
            return@launch
        }
        if (due) check()
    }

    suspend fun setFrequency(value: UpdateFrequency) {
        store.edit {
            it[frequencyKey] = value.key
            it.remove(legacyEnabled)
        }
    }

    suspend fun skip(versionName: String) {
        store.edit { it[skipped] = versionName }
    }

    private var pending: Deferred<UpdateCheckResult>? = null

    // An explicit tap can join a foreground check and always sees the result, even if skipped.
    suspend fun check(): UpdateCheckResult = synchronized(this) {
        pending?.takeIf { it.isActive } ?: scope.async {
            val result = fetch(version)
            if (result !is UpdateCheckResult.Failed) {
                try {
                    store.edit { prefs ->
                        if (result is UpdateAvailable) {
                            prefs[latest] = result.latestVersion
                            prefs[url] = result.releaseUrl
                            prefs[notes] = result.notes
                        } else {
                            prefs.remove(latest)
                            prefs.remove(url)
                            prefs.remove(notes)
                        }
                    }
                } catch (_: IOException) {
                    // The manual result is still useful if the cache cannot be written.
                }
            }
            result
        }.also { pending = it }
    }.await()
}
