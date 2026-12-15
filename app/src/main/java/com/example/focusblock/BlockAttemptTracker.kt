package com.example.focusblock

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object BlockAttemptTracker {

    const val KEY_ATTEMPT_DATE = "attempt_date"
    const val KEY_ATTEMPT_TOTAL_TODAY = "attempt_total_today"
    private const val KEY_ATTEMPT_COUNT_PREFIX = "attempt_count_"

    private fun getTodayDateString(): String {
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    }

    private fun getPrefs(context: Context): SharedPreferences {
        return context.getSharedPreferences(
            FocusBlockAccessibilityService.PREFS_NAME,
            Context.MODE_PRIVATE
        )
    }

    private fun ensureToday(prefs: SharedPreferences) {
        val today = getTodayDateString()
        val savedDate = prefs.getString(KEY_ATTEMPT_DATE, null)
        if (savedDate == today) return

        val oldPackageKeys = prefs.all.keys.filter { it.startsWith(KEY_ATTEMPT_COUNT_PREFIX) }
        prefs.edit {
            oldPackageKeys.forEach { remove(it) }
            putInt(KEY_ATTEMPT_TOTAL_TODAY, 0)
            putString(KEY_ATTEMPT_DATE, today)
        }
    }

    @Synchronized
    fun incrementAndGetCount(context: Context, packageName: String): Int {
        val prefs = getPrefs(context)
        ensureToday(prefs)

        val pkgKey = "$KEY_ATTEMPT_COUNT_PREFIX$packageName"
        val newPkgCount = prefs.getInt(pkgKey, 0) + 1
        val newTotalToday = prefs.getInt(KEY_ATTEMPT_TOTAL_TODAY, 0) + 1

        prefs.edit {
            putInt(pkgKey, newPkgCount)
            putInt(KEY_ATTEMPT_TOTAL_TODAY, newTotalToday)
        }
        return newPkgCount
    }

    @Synchronized
    fun getTotalAttemptsToday(context: Context): Int {
        val prefs = getPrefs(context)
        ensureToday(prefs)
        return prefs.getInt(KEY_ATTEMPT_TOTAL_TODAY, 0)
    }
}
