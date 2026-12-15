package com.example.focusblock

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.provider.Settings
import android.telecom.TelecomManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.widget.Toast
import androidx.core.content.edit
import java.util.Calendar

class FocusBlockAccessibilityService : AccessibilityService() {

    private var lastToastElapsedMs: Long = 0L
    private var lastBlockElapsedMs: Long = 0L

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)) {
            return
        }

        val currentPackage = event.packageName?.toString() ?: return
        if (currentPackage == packageName) return

        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)

        // 1. ตรวจสอบ Lockdown Mode ก่อนเป็นอันดับแรก
        val isLockdownEnabled = prefs.getBoolean(KEY_LOCKDOWN_ENABLED, false)
        if (isLockdownEnabled) {
            val startMinutes = prefs.getInt(
                KEY_LOCKDOWN_START_MINUTES,
                DEFAULT_LOCKDOWN_START_MINUTES,
            )
            val endMinutes = prefs.getInt(
                KEY_LOCKDOWN_END_MINUTES,
                DEFAULT_LOCKDOWN_END_MINUTES,
            )
            if (isWithinLockdownWindow(startMinutes, endMinutes)) {
                if (!isLockdownWhitelisted(currentPackage)) {
                    triggerBlockOverlay(
                        blockedPackage = currentPackage,
                        reason = BlockOverlayActivity.REASON_LOCKDOWN,
                        fallbackToast = "🔒 อยู่ในช่วง Lockdown (ปลดล็อกเวลา ${formatMinutesAsTime(endMinutes)})"
                    )
                }
                return
            }
        }

        // 2. ตรวจสอบโหมดโฟกัสปกติ / Hardcore Mode
        val isFocusing = prefs.getBoolean(KEY_IS_FOCUSING, false)
        if (!isFocusing) return

        val focusEndTime = prefs.getLong(KEY_FOCUS_END_TIME, 0L)
        val nowWallMs = System.currentTimeMillis()
        if (focusEndTime <= 0L || nowWallMs >= focusEndTime) {
            prefs.edit {
                putBoolean(KEY_IS_FOCUSING, false)
                putLong(KEY_FOCUS_END_TIME, 0L)
            }
            return
        }

        val isHardcore = prefs.getBoolean(KEY_IS_HARDCORE_MODE, false)
        val blockedPackages = prefs.getStringSet(KEY_BLOCKED_PACKAGES, emptySet()) ?: emptySet()
        val isSettingsBlocked = isHardcore && currentPackage == SETTINGS_PACKAGE

        if (isSettingsBlocked || blockedPackages.contains(currentPackage)) {
            val fallbackMessage = when {
                isSettingsBlocked -> "🔒 Hardcore Mode: ไม่อนุญาตให้เข้าตั้งค่าระหว่างโฟกัส!"
                isHardcore -> "🔥 Hardcore Mode ทำงานอยู่! แอปนี้ถูกบล็อกจนกว่าเวลาจะหมด"
                else -> "🎯 กำลังโฟกัสอยู่! แอปนี้ถูกบล็อกชั่วคราว"
            }
            triggerBlockOverlay(
                blockedPackage = currentPackage,
                reason = BlockOverlayActivity.REASON_FOCUS,
                fallbackToast = fallbackMessage
            )
        }
    }

    private fun triggerBlockOverlay(
        blockedPackage: String,
        reason: String,
        fallbackToast: String
    ) {
        val nowElapsed = SystemClock.elapsedRealtime()
        if (nowElapsed - lastBlockElapsedMs < BLOCK_COOLDOWN_MS) {
            return
        }
        lastBlockElapsedMs = nowElapsed

        val attemptCount = BlockAttemptTracker.incrementAndGetCount(this, blockedPackage)
        val appName = getAppDisplayName(blockedPackage)

        val overlayIntent = Intent(this, BlockOverlayActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
            putExtra(BlockOverlayActivity.EXTRA_BLOCKED_PACKAGE_NAME, blockedPackage)
            putExtra(BlockOverlayActivity.EXTRA_BLOCKED_APP_NAME, appName)
            putExtra(BlockOverlayActivity.EXTRA_ATTEMPT_COUNT, attemptCount)
            putExtra(BlockOverlayActivity.EXTRA_BLOCK_REASON, reason)
        }

        runCatching {
            startActivity(overlayIntent)
        }.onFailure {
            performGlobalAction(GLOBAL_ACTION_HOME)
            showThrottledToast(fallbackToast)
        }
    }

    private fun getAppDisplayName(targetPackage: String): String {
        return runCatching {
            val appInfo = packageManager.getApplicationInfo(targetPackage, 0)
            packageManager.getApplicationLabel(appInfo).toString()
        }.getOrDefault(targetPackage)
    }

    private fun isLockdownWhitelisted(targetPackage: String): Boolean {
        if (targetPackage == packageName || targetPackage == SYSTEM_UI_PACKAGE) {
            return true
        }

        // Default Home Launcher ของเครื่อง (ดึงแบบ dynamic)
        val defaultLauncher = getDefaultLauncherPackage()
        if (defaultLauncher != null && targetPackage == defaultLauncher) {
            return true
        }

        // Default Dialer ของเครื่อง
        val telecomManager = getSystemService(TELECOM_SERVICE) as? TelecomManager
        val defaultDialer = telecomManager?.defaultDialerPackage
        if (defaultDialer != null && targetPackage == defaultDialer) {
            return true
        }

        val lowerPkg = targetPackage.lowercase()
        return LOCKDOWN_WHITELIST_KEYWORDS.any { keyword -> lowerPkg.contains(keyword) }
    }

    private fun getDefaultLauncherPackage(): String? {
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val resolveInfo = packageManager.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
        return resolveInfo?.activityInfo?.packageName
    }

    private fun showThrottledToast(message: String) {
        val nowElapsed = SystemClock.elapsedRealtime()
        if (nowElapsed - lastToastElapsedMs >= TOAST_COOLDOWN_MS) {
            lastToastElapsedMs = nowElapsed
            Toast.makeText(
                applicationContext,
                message,
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    override fun onInterrupt() {
        // ไม่ต้องดำเนินการเพิ่มเติมเมื่อ service ถูกขัดจังหวะ
    }

    companion object {
        const val PREFS_NAME = "focusblock_prefs"
        const val KEY_IS_FOCUSING = "is_focusing"
        const val KEY_BLOCKED_PACKAGES = "blocked_packages"
        const val KEY_IS_HARDCORE_MODE = "is_hardcore_mode"
        const val KEY_FOCUS_END_TIME = "focus_end_time"

        const val KEY_LOCKDOWN_ENABLED = "lockdown_enabled"
        const val KEY_LOCKDOWN_START_MINUTES = "lockdown_start_minutes"
        const val KEY_LOCKDOWN_END_MINUTES = "lockdown_end_minutes"
        const val DEFAULT_LOCKDOWN_START_MINUTES = 23 * 60 // 23:00 = 1380
        const val DEFAULT_LOCKDOWN_END_MINUTES = 6 * 60    // 06:00 = 360

        private const val SETTINGS_PACKAGE = "com.android.settings"
        private const val SYSTEM_UI_PACKAGE = "com.android.systemui"
        private const val TOAST_COOLDOWN_MS = 1500L
        private const val BLOCK_COOLDOWN_MS = 1800L

        private val LOCKDOWN_WHITELIST_KEYWORDS = listOf(
            "dialer",
            "telecom",
            "incallui",
            "contacts",
            "deskclock",
            "clock",
            "alarm",
        )

        fun getCurrentMinutesOfDay(): Int {
            val calendar = Calendar.getInstance()
            return calendar.get(Calendar.HOUR_OF_DAY) * 60 + calendar.get(Calendar.MINUTE)
        }

        fun isWithinLockdownWindow(
            startMinutes: Int,
            endMinutes: Int,
            nowMinutes: Int = getCurrentMinutesOfDay(),
        ): Boolean {
            return when {
                startMinutes == endMinutes -> false
                startMinutes < endMinutes -> nowMinutes in startMinutes until endMinutes
                else -> nowMinutes >= startMinutes || nowMinutes < endMinutes
            }
        }

        fun formatMinutesAsTime(totalMinutes: Int): String {
            val normalized = ((totalMinutes % 1440) + 1440) % 1440
            val hours = normalized / 60
            val minutes = normalized % 60
            return "%02d:%02d".format(hours, minutes)
        }

        fun isEnabled(context: Context): Boolean {
            val expectedComponent = ComponentName(context, FocusBlockAccessibilityService::class.java)
            val am = context.getSystemService(ACCESSIBILITY_SERVICE) as? AccessibilityManager
            val enabledServices = am
                ?.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                .orEmpty()

            if (enabledServices.any { info ->
                    val serviceInfo = info.resolveInfo?.serviceInfo ?: return@any false
                    ComponentName(serviceInfo.packageName, serviceInfo.name) == expectedComponent
                }
            ) {
                return true
            }

            val enabledSetting = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false

            return enabledSetting.split(':').any { entry ->
                ComponentName.unflattenFromString(entry) == expectedComponent
            }
        }
    }
}
