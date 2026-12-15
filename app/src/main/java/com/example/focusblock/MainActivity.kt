package com.example.focusblock

import android.Manifest
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

data class InstalledApp(
    val name: String,
    val packageName: String,
    val resolveInfo: ResolveInfo
)

private const val DEFAULT_FOCUS_SECONDS = 25 * 60
private const val KEY_FOCUS_TOTAL_SECONDS = "focus_total_seconds"
private const val KEY_LAST_DURATION_SECONDS = "last_duration_seconds"
private val PRESET_DURATION_MINUTES = listOf(15, 25, 50)

private val BgDark = Color(0xFF0F111A)
private val CardDark = Color(0xFF1A1D2B)
private val SurfaceItem = Color(0xFF232738)
private val PurpleAccent = Color(0xFF7C5CFF)
private val GreenAccent = Color(0xFF22C55E)
private val OrangeAccent = Color(0xFFF59E0B)
private val RedAccent = Color(0xFFEF4444)
private val TextSecondary = Color(0xFF9CA3AF)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = BgDark,
                    surface = CardDark,
                    primary = PurpleAccent
                )
            ) {
                FocusBlockScreen()
            }
        }
    }
}

@Composable
fun FocusBlockScreen() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val density = LocalDensity.current
    val prefs = remember {
        context.getSharedPreferences(FocusBlockAccessibilityService.PREFS_NAME, Context.MODE_PRIVATE)
    }

    // ขอสิทธิ์แจ้งเตือนบน Android 13+ (POST_NOTIFICATIONS)
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { /* แจ้งเตือนจะทำงานอัตโนมัติเมื่อผู้ใช้กดอนุญาต */ }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // สถานะสิทธิ์ Accessibility Service (อัปเดตอัตโนมัติทุกครั้งที่กลับเข้าแอป)
    var isAccessibilityEnabled by remember {
        mutableStateOf(FocusBlockAccessibilityService.isEnabled(context))
    }

    // สถานะ Hardcore Mode
    var isHardcoreMode by remember {
        mutableStateOf(prefs.getBoolean(FocusBlockAccessibilityService.KEY_IS_HARDCORE_MODE, false))
    }

    // สถานะ Lockdown Mode (ล็อกทั้งเครื่องตามช่วงเวลา)
    var isLockdownEnabled by remember {
        mutableStateOf(prefs.getBoolean(FocusBlockAccessibilityService.KEY_LOCKDOWN_ENABLED, false))
    }
    var lockdownStartMinutes by remember {
        mutableIntStateOf(
            prefs.getInt(
                FocusBlockAccessibilityService.KEY_LOCKDOWN_START_MINUTES,
                FocusBlockAccessibilityService.DEFAULT_LOCKDOWN_START_MINUTES
            )
        )
    }
    var lockdownEndMinutes by remember {
        mutableIntStateOf(
            prefs.getInt(
                FocusBlockAccessibilityService.KEY_LOCKDOWN_END_MINUTES,
                FocusBlockAccessibilityService.DEFAULT_LOCKDOWN_END_MINUTES
            )
        )
    }
    var currentMinutesOfDay by remember {
        mutableIntStateOf(FocusBlockAccessibilityService.getCurrentMinutesOfDay())
    }

    // อัปเดตเวลาปัจจุบันทุกนาทีเพื่อให้สถานะ Lockdown เปลี่ยนแบบเรียลไทม์
    LaunchedEffect(Unit) {
        while (true) {
            currentMinutesOfDay = FocusBlockAccessibilityService.getCurrentMinutesOfDay()
            val millisUntilNextMinute = 60_000L - (System.currentTimeMillis() % 60_000L)
            delay(millisUntilNextMinute.coerceAtLeast(1000L))
        }
    }

    val isInLockdownWindow = FocusBlockAccessibilityService.isWithinLockdownWindow(
        startMinutes = lockdownStartMinutes,
        endMinutes = lockdownEndMinutes,
        nowMinutes = currentMinutesOfDay
    )
    val isLockdownActiveNow = isLockdownEnabled && isInLockdownWindow

    // กู้คืนสถานะตัวจับเวลาจาก Timestamp จริง และโหลดระยะเวลาล่าสุดที่ผู้ใช้ตั้งไว้
    val initialSession = remember {
        val savedFocusing = prefs.getBoolean(FocusBlockAccessibilityService.KEY_IS_FOCUSING, false)
        val savedEndTime = prefs.getLong(FocusBlockAccessibilityService.KEY_FOCUS_END_TIME, 0L)
        val fallbackTotal = prefs.getInt(KEY_FOCUS_TOTAL_SECONDS, DEFAULT_FOCUS_SECONDS)
        val lastDuration = prefs.getInt(KEY_LAST_DURATION_SECONDS, fallbackTotal).coerceAtLeast(60)
        val now = System.currentTimeMillis()
        when {
            savedFocusing && savedEndTime > now -> {
                val leftSec = ((savedEndTime - now + 999L) / 1000L).toInt().coerceAtLeast(1)
                Triple(lastDuration.coerceAtLeast(leftSec), leftSec, savedEndTime)
            }
            else -> {
                if (savedFocusing) {
                    prefs.edit {
                        putBoolean(FocusBlockAccessibilityService.KEY_IS_FOCUSING, false)
                        putLong(FocusBlockAccessibilityService.KEY_FOCUS_END_TIME, 0L)
                    }
                }
                Triple(lastDuration, lastDuration, 0L)
            }
        }
    }

    var totalSeconds by remember { mutableIntStateOf(initialSession.first) }
    var remainingSeconds by remember { mutableIntStateOf(initialSession.second) }
    var focusEndTime by remember { mutableLongStateOf(initialSession.third) }
    var isRunning by remember { mutableStateOf(initialSession.third > 0L) }
    var showCustomDurationDialog by remember { mutableStateOf(false) }
    var isAlarming by remember {
        mutableStateOf(prefs.getBoolean(FocusTimerService.KEY_IS_ALARMING, false))
    }
    var totalAttemptsToday by remember {
        mutableIntStateOf(BlockAttemptTracker.getTotalAttemptsToday(context))
    }

    val isHardcoreLocked = isRunning && isHardcoreMode

    // ฟังการเปลี่ยนแปลงสถานะ is_alarming และยอดดึงสติรายวันแบบเรียลไทม์ขณะเปิดหน้าแอปอยู่
    DisposableEffect(prefs) {
        val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { sharedPrefs, key ->
            when (key) {
                FocusTimerService.KEY_IS_ALARMING -> {
                    isAlarming = sharedPrefs.getBoolean(FocusTimerService.KEY_IS_ALARMING, false)
                }
                BlockAttemptTracker.KEY_ATTEMPT_TOTAL_TODAY,
                BlockAttemptTracker.KEY_ATTEMPT_DATE -> {
                    totalAttemptsToday = BlockAttemptTracker.getTotalAttemptsToday(context)
                }
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
        onDispose {
            prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
        }
    }

    // ซิงก์สถานะสิทธิ์, Foreground Service และเวลาที่เหลือจริงทุกครั้งที่กลับเข้าแอป (ON_RESUME)
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isAccessibilityEnabled = FocusBlockAccessibilityService.isEnabled(context)
                isAlarming = prefs.getBoolean(FocusTimerService.KEY_IS_ALARMING, false)
                totalAttemptsToday = BlockAttemptTracker.getTotalAttemptsToday(context)
                isHardcoreMode = prefs.getBoolean(
                    FocusBlockAccessibilityService.KEY_IS_HARDCORE_MODE,
                    false
                )
                isLockdownEnabled = prefs.getBoolean(
                    FocusBlockAccessibilityService.KEY_LOCKDOWN_ENABLED,
                    false
                )
                lockdownStartMinutes = prefs.getInt(
                    FocusBlockAccessibilityService.KEY_LOCKDOWN_START_MINUTES,
                    FocusBlockAccessibilityService.DEFAULT_LOCKDOWN_START_MINUTES
                )
                lockdownEndMinutes = prefs.getInt(
                    FocusBlockAccessibilityService.KEY_LOCKDOWN_END_MINUTES,
                    FocusBlockAccessibilityService.DEFAULT_LOCKDOWN_END_MINUTES
                )
                currentMinutesOfDay = FocusBlockAccessibilityService.getCurrentMinutesOfDay()

                val savedFocusing = prefs.getBoolean(
                    FocusBlockAccessibilityService.KEY_IS_FOCUSING,
                    false
                )
                val savedEndTime = prefs.getLong(
                    FocusBlockAccessibilityService.KEY_FOCUS_END_TIME,
                    0L
                )
                val now = System.currentTimeMillis()

                when {
                    savedFocusing && savedEndTime > now -> {
                        val leftSec = ((savedEndTime - now + 999L) / 1000L).toInt().coerceAtLeast(1)
                        totalSeconds = prefs.getInt(KEY_FOCUS_TOTAL_SECONDS, totalSeconds)
                            .coerceAtLeast(leftSec)
                        remainingSeconds = leftSec
                        focusEndTime = savedEndTime
                        isRunning = true
                        FocusTimerService.start(context)
                    }
                    savedFocusing && savedEndTime <= now -> {
                        prefs.edit {
                            putBoolean(FocusBlockAccessibilityService.KEY_IS_FOCUSING, false)
                            putLong(FocusBlockAccessibilityService.KEY_FOCUS_END_TIME, 0L)
                        }
                        if (!isAlarming) {
                            FocusTimerService.stop(context)
                        }
                        isRunning = false
                        focusEndTime = 0L
                        remainingSeconds = 0
                    }
                    isRunning -> {
                        isRunning = false
                        focusEndTime = 0L
                        remainingSeconds = 0
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // โหลดรายชื่อแอปจริงในเครื่องแบบ Asynchronous เพื่อไม่ให้ UI กระตุก
    var installedApps by remember { mutableStateOf<List<InstalledApp>>(emptyList()) }
    var isLoadingApps by remember { mutableStateOf(true) }
    val appIconCache = remember { mutableStateMapOf<String, ImageBitmap>() }
    val iconSizePx = remember(density) { with(density) { 40.dp.roundToPx() } }

    LaunchedEffect(Unit) {
        installedApps = withContext(Dispatchers.IO) {
            val pm = context.packageManager
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
                .map { info ->
                    InstalledApp(
                        name = info.loadLabel(pm).toString(),
                        packageName = info.activityInfo.packageName,
                        resolveInfo = info
                    )
                }
                .distinctBy { it.packageName }
                .filter { it.packageName != context.packageName }
                .sortedBy { it.name.lowercase() }
        }
        isLoadingApps = false
    }

    // โหลดรายการแอปที่เคยเลือกบล็อกไว้จาก SharedPreferences
    var blockedPackages by remember {
        mutableStateOf(
            prefs.getStringSet(FocusBlockAccessibilityService.KEY_BLOCKED_PACKAGES, emptySet())
                ?.toSet() ?: emptySet()
        )
    }
    var searchQuery by remember { mutableStateOf("") }

    // เงื่อนไขการแสดงรายการแอป:
    // - ช่องค้นหาว่าง: แสดงเฉพาะแอปที่เปิดบล็อกไว้แล้ว
    // - พิมพ์ค้นหา: แสดงแอปที่ชื่อหรือ packageName ตรงกับคำค้นหา
    val displayedApps = remember(searchQuery, installedApps, blockedPackages) {
        if (searchQuery.isBlank()) {
            installedApps.filter { blockedPackages.contains(it.packageName) }
        } else {
            installedApps.filter {
                it.name.contains(searchQuery, ignoreCase = true) ||
                        it.packageName.contains(searchQuery, ignoreCase = true)
            }
        }
    }

    // นับเวลาถอยหลังอิงตาม focusEndTime จริง และเคลียร์ค่าเมื่อครบเวลา
    LaunchedEffect(isRunning, focusEndTime) {
        if (!isRunning || focusEndTime <= 0L) return@LaunchedEffect

        while (true) {
            val remainingMs = focusEndTime - System.currentTimeMillis()
            if (remainingMs <= 0L) {
                remainingSeconds = 0
                isRunning = false
                focusEndTime = 0L
                prefs.edit {
                    putBoolean(FocusBlockAccessibilityService.KEY_IS_FOCUSING, false)
                    putLong(FocusBlockAccessibilityService.KEY_FOCUS_END_TIME, 0L)
                }
                break
            } else {
                remainingSeconds = ((remainingMs + 999L) / 1000L).toInt()
                delay(minOf(250L, remainingMs))
            }
        }
    }

    val progress = if (totalSeconds > 0) remainingSeconds.toFloat() / totalSeconds.toFloat() else 0f
    val timeDisplayText = FocusTimerService.formatFocusDuration(remainingSeconds)
    val isCustomDurationSelected = PRESET_DURATION_MINUTES.none { totalSeconds == it * 60 }
    val statusText = when {
        isLockdownActiveNow -> "🔒 Lockdown"
        isHardcoreLocked -> "🔥 Hardcore Mode"
        isRunning -> "● กำลังโฟกัส"
        remainingSeconds in 1 until totalSeconds -> "● หยุดชั่วคราว"
        else -> "● พร้อมโฟกัส"
    }
    val statusColor = when {
        isLockdownActiveNow -> RedAccent
        isHardcoreLocked -> RedAccent
        isRunning -> GreenAccent
        remainingSeconds in 1 until totalSeconds -> OrangeAccent
        else -> PurpleAccent
    }

    Scaffold(
        containerColor = BgDark
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 32.dp)
        ) {
            // หัวข้อแอป
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "🎯 FocusBlock",
                        color = Color.White,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold
                    )
                    val isLockedBadge = isLockdownActiveNow || isHardcoreLocked
                    Surface(
                        color = if (isLockedBadge) RedAccent.copy(alpha = 0.2f) else CardDark,
                        border = if (isLockedBadge) BorderStroke(1.dp, RedAccent) else null,
                        shape = RoundedCornerShape(20.dp)
                    ) {
                        Text(
                            text = statusText,
                            color = statusColor,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            // ป้ายสรุปยอดดึงสติรายวัน
            item {
                Surface(
                    color = CardDark,
                    border = BorderStroke(1.dp, PurpleAccent.copy(alpha = 0.35f)),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "🛡️ วันนี้ดึงสติไปได้แล้ว $totalAttemptsToday ครั้ง",
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (totalAttemptsToday > 0) {
                            Text(
                                text = "เยี่ยมมาก!",
                                color = GreenAccent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            // แถบแจ้งเตือนเมื่อกำลังอยู่ใน Hardcore Mode
            if (isHardcoreLocked) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = RedAccent.copy(alpha = 0.16f)),
                        border = BorderStroke(1.dp, RedAccent),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "🔥 กำลังอยู่ใน Hardcore Mode",
                                color = RedAccent,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "ระบบล็อกปุ่มหยุด รีเซ็ต รายการแอปที่บล็อก และการตั้งค่าเครื่องจนกว่าเวลาจะหมด",
                                color = Color.White.copy(alpha = 0.9f),
                                fontSize = 13.sp
                            )
                        }
                    }
                }
            }

            // การ์ดสถานะ Accessibility Service
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = CardDark),
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (isAccessibilityEnabled) {
                            GreenAccent.copy(alpha = 0.4f)
                        } else {
                            OrangeAccent.copy(alpha = 0.6f)
                        }
                    ),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = if (isAccessibilityEnabled) {
                                "✅ สิทธิ์ Accessibility Service เปิดอยู่"
                            } else {
                                "⚠️ ยังไม่ได้เปิดสิทธิ์ Accessibility Service"
                            },
                            color = if (isAccessibilityEnabled) GreenAccent else OrangeAccent,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (isAccessibilityEnabled) {
                                "ระบบพร้อมบล็อกแอปที่เลือกไว้ทันทีเมื่อคุณเริ่มโฟกัส"
                            } else {
                                "เปิดสิทธิ์ให้ FocusBlock ในหน้าการตั้งค่าการเข้าถึง เพื่อให้ระบบดีดออกจากแอปที่ถูกบล็อกได้จริง"
                            },
                            color = TextSecondary,
                            fontSize = 13.sp
                        )
                        if (!isAccessibilityEnabled) {
                            Button(
                                onClick = {
                                    val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    }
                                    context.startActivity(intent)
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = OrangeAccent),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "เปิดหน้าตั้งค่า Accessibility",
                                    color = BgDark,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }

            // การ์ดนาฬิกาจับเวลา
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = CardDark),
                    border = if (isHardcoreLocked) BorderStroke(1.dp, RedAccent.copy(alpha = 0.7f)) else null,
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        // วงแหวนจับเวลา (แตะเพื่อเปิด Dialog กำหนดเวลาเองได้เมื่อยังไม่เริ่มจับเวลา)
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(200.dp)
                                .clip(CircleShape)
                                .clickable(enabled = !isRunning) {
                                    showCustomDurationDialog = true
                                }
                        ) {
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val stroke = Stroke(width = 14.dp.toPx(), cap = StrokeCap.Round)
                                drawArc(
                                    color = SurfaceItem,
                                    startAngle = 0f,
                                    sweepAngle = 360f,
                                    useCenter = false,
                                    style = stroke
                                )
                                drawArc(
                                    color = if (isHardcoreLocked) RedAccent else PurpleAccent,
                                    startAngle = -90f,
                                    sweepAngle = 360f * progress,
                                    useCenter = false,
                                    style = stroke
                                )
                            }
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.padding(horizontal = 20.dp)
                            ) {
                                Text(
                                    text = timeDisplayText,
                                    color = Color.White,
                                    fontSize = if (remainingSeconds >= 3600) 32.sp else 44.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false
                                )
                                Text(
                                    text = "บล็อกไว้ ${blockedPackages.size} แอป",
                                    color = TextSecondary,
                                    fontSize = 13.sp
                                )
                                if (!isRunning) {
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = "แตะเพื่อปรับเวลา",
                                        color = PurpleAccent,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(20.dp))

                        // ปุ่มเริ่ม / หยุด / รีเซ็ต
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Button(
                                enabled = !isHardcoreLocked,
                                onClick = {
                                    if (isRunning) {
                                        isRunning = false
                                        focusEndTime = 0L
                                        prefs.edit {
                                            putBoolean(FocusBlockAccessibilityService.KEY_IS_FOCUSING, false)
                                            putLong(FocusBlockAccessibilityService.KEY_FOCUS_END_TIME, 0L)
                                        }
                                        FocusTimerService.stop(context)
                                    } else {
                                        val startSeconds = if (remainingSeconds <= 0) {
                                            totalSeconds
                                        } else {
                                            remainingSeconds
                                        }
                                        val endTime = System.currentTimeMillis() + (startSeconds * 1000L)
                                        remainingSeconds = startSeconds
                                        focusEndTime = endTime
                                        isRunning = true
                                        prefs.edit {
                                            putBoolean(FocusBlockAccessibilityService.KEY_IS_FOCUSING, true)
                                            putLong(FocusBlockAccessibilityService.KEY_FOCUS_END_TIME, endTime)
                                            putInt(KEY_FOCUS_TOTAL_SECONDS, totalSeconds)
                                            putInt(KEY_LAST_DURATION_SECONDS, totalSeconds)
                                        }
                                        showCustomDurationDialog = false
                                        FocusTimerService.start(context)
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = PurpleAccent,
                                    disabledContainerColor = RedAccent.copy(alpha = 0.28f),
                                    disabledContentColor = RedAccent
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = when {
                                        isHardcoreLocked -> "🔒 ล็อกโหมด Hardcore"
                                        isRunning -> "⏸ หยุดชั่วคราว"
                                        else -> "▶ เริ่มโฟกัส"
                                    },
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            OutlinedButton(
                                enabled = !isHardcoreLocked,
                                onClick = {
                                    isRunning = false
                                    focusEndTime = 0L
                                    remainingSeconds = totalSeconds
                                    prefs.edit {
                                        putBoolean(FocusBlockAccessibilityService.KEY_IS_FOCUSING, false)
                                        putLong(FocusBlockAccessibilityService.KEY_FOCUS_END_TIME, 0L)
                                    }
                                    FocusTimerService.stop(context)
                                },
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(
                                    text = "↺ รีเซ็ต",
                                    color = if (isHardcoreLocked) TextSecondary else Color.White
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        // ปุ่มเวลาสำเร็จรูป (15/25/50 น.) + ปุ่มกำหนดเอง
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            PRESET_DURATION_MINUTES.forEach { mins ->
                                val selected = totalSeconds == mins * 60
                                FilterChip(
                                    enabled = !isRunning,
                                    selected = selected,
                                    onClick = {
                                        val newSeconds = mins * 60
                                        isRunning = false
                                        focusEndTime = 0L
                                        totalSeconds = newSeconds
                                        remainingSeconds = newSeconds
                                        prefs.edit {
                                            putBoolean(FocusBlockAccessibilityService.KEY_IS_FOCUSING, false)
                                            putLong(FocusBlockAccessibilityService.KEY_FOCUS_END_TIME, 0L)
                                            putInt(KEY_FOCUS_TOTAL_SECONDS, newSeconds)
                                            putInt(KEY_LAST_DURATION_SECONDS, newSeconds)
                                        }
                                        FocusTimerService.stop(context)
                                    },
                                    label = {
                                        Text(
                                            text = "${mins}น.",
                                            fontSize = 12.sp,
                                            maxLines = 1,
                                            softWrap = false,
                                            textAlign = TextAlign.Center,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    },
                                    modifier = Modifier.weight(0.9f)
                                )
                            }

                            FilterChip(
                                enabled = !isRunning,
                                selected = isCustomDurationSelected,
                                onClick = { showCustomDurationDialog = true },
                                label = {
                                    Text(
                                        text = "⏱ กำหนดเอง",
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        softWrap = false,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                },
                                modifier = Modifier.weight(1.45f)
                            )
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        // สวิตช์เปิด-ปิด Hardcore Mode
                        Surface(
                            color = if (isHardcoreMode) RedAccent.copy(alpha = 0.12f) else SurfaceItem,
                            border = if (isHardcoreMode) {
                                BorderStroke(1.dp, RedAccent.copy(alpha = 0.5f))
                            } else {
                                null
                            },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                    Text(
                                        text = "🔥 Hardcore Mode",
                                        color = if (isHardcoreMode) RedAccent else Color.White,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "ล็อกปุ่มหยุด/รีเซ็ตและรายการบล็อกจนกว่าเวลาจะหมด",
                                        color = TextSecondary,
                                        fontSize = 12.sp
                                    )
                                }
                                Switch(
                                    enabled = !isHardcoreLocked,
                                    checked = isHardcoreMode,
                                    onCheckedChange = { checked ->
                                        isHardcoreMode = checked
                                        prefs.edit {
                                            putBoolean(
                                                FocusBlockAccessibilityService.KEY_IS_HARDCORE_MODE,
                                                checked
                                            )
                                        }
                                    },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = Color.White,
                                        checkedTrackColor = RedAccent
                                    )
                                )
                            }
                        }
                    }
                }
            }

            // การ์ด Lockdown Mode (ล็อกทั้งเครื่องตามช่วงเวลา)
            item {
                val startTimeText = FocusBlockAccessibilityService.formatMinutesAsTime(lockdownStartMinutes)
                val endTimeText = FocusBlockAccessibilityService.formatMinutesAsTime(lockdownEndMinutes)
                val isInvalidSameTime = lockdownStartMinutes == lockdownEndMinutes

                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = if (isLockdownActiveNow) {
                            RedAccent.copy(alpha = 0.14f)
                        } else {
                            CardDark
                        }
                    ),
                    border = when {
                        isLockdownActiveNow -> BorderStroke(1.5.dp, RedAccent)
                        isLockdownEnabled -> BorderStroke(1.dp, OrangeAccent.copy(alpha = 0.5f))
                        else -> null
                    },
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                Text(
                                    text = "🔒 Lockdown Mode",
                                    color = if (isLockdownActiveNow) RedAccent else Color.White,
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "ล็อกทุกแอปตามช่วงเวลา (ยกเว้นโทรและนาฬิกาปลุก)",
                                    color = TextSecondary,
                                    fontSize = 12.sp
                                )
                            }
                            Switch(
                                enabled = !isLockdownActiveNow,
                                checked = isLockdownEnabled,
                                onCheckedChange = { checked ->
                                    isLockdownEnabled = checked
                                    currentMinutesOfDay = FocusBlockAccessibilityService.getCurrentMinutesOfDay()
                                    prefs.edit {
                                        putBoolean(
                                            FocusBlockAccessibilityService.KEY_LOCKDOWN_ENABLED,
                                            checked
                                        )
                                        putInt(
                                            FocusBlockAccessibilityService.KEY_LOCKDOWN_START_MINUTES,
                                            lockdownStartMinutes
                                        )
                                        putInt(
                                            FocusBlockAccessibilityService.KEY_LOCKDOWN_END_MINUTES,
                                            lockdownEndMinutes
                                        )
                                    }
                                },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = if (isLockdownActiveNow) RedAccent else OrangeAccent
                                )
                            )
                        }

                        // แถบสถานะ Lockdown
                        Surface(
                            color = when {
                                isLockdownActiveNow -> RedAccent.copy(alpha = 0.2f)
                                isLockdownEnabled -> OrangeAccent.copy(alpha = 0.14f)
                                else -> SurfaceItem
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = when {
                                    isLockdownActiveNow ->
                                        "🔴 กำลังอยู่ในช่วง Lockdown (ปลดล็อกเวลา $endTimeText) • ล็อกการแก้ไขชั่วคราว"
                                    isLockdownEnabled && isInvalidSameTime ->
                                        "⚠️ เวลาเริ่มและเวลาจบเหมือนกัน กรุณาตั้งช่วงเวลาให้ต่างกัน"
                                    isLockdownEnabled ->
                                        "⏳ รอถึงเวลา Lockdown ($startTimeText - $endTimeText)"
                                    else ->
                                        "ปิดใช้งานอยู่ • เลือกช่วงเวลาแล้วเปิดสวิตช์ด้านบน"
                                },
                                color = when {
                                    isLockdownActiveNow -> RedAccent
                                    isLockdownEnabled -> OrangeAccent
                                    else -> TextSecondary
                                },
                                fontSize = 13.sp,
                                fontWeight = if (isLockdownEnabled) FontWeight.SemiBold else FontWeight.Normal,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                            )
                        }

                        // ปุ่มตั้งเวลาเริ่ม และ เวลาจบ ด้วย TimePickerDialog
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedButton(
                                enabled = !isLockdownActiveNow,
                                onClick = {
                                    TimePickerDialog(
                                        context,
                                        { _, hourOfDay, minute ->
                                            val newMinutes = hourOfDay * 60 + minute
                                            lockdownStartMinutes = newMinutes
                                            currentMinutesOfDay =
                                                FocusBlockAccessibilityService.getCurrentMinutesOfDay()
                                            prefs.edit {
                                                putInt(
                                                    FocusBlockAccessibilityService.KEY_LOCKDOWN_START_MINUTES,
                                                    newMinutes
                                                )
                                            }
                                        },
                                        lockdownStartMinutes / 60,
                                        lockdownStartMinutes % 60,
                                        true
                                    ).show()
                                },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        text = "เวลาเริ่ม",
                                        color = TextSecondary,
                                        fontSize = 11.sp
                                    )
                                    Text(
                                        text = startTimeText,
                                        color = if (isLockdownActiveNow) TextSecondary else Color.White,
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }

                            OutlinedButton(
                                enabled = !isLockdownActiveNow,
                                onClick = {
                                    TimePickerDialog(
                                        context,
                                        { _, hourOfDay, minute ->
                                            val newMinutes = hourOfDay * 60 + minute
                                            lockdownEndMinutes = newMinutes
                                            currentMinutesOfDay =
                                                FocusBlockAccessibilityService.getCurrentMinutesOfDay()
                                            prefs.edit {
                                                putInt(
                                                    FocusBlockAccessibilityService.KEY_LOCKDOWN_END_MINUTES,
                                                    newMinutes
                                                )
                                            }
                                        },
                                        lockdownEndMinutes / 60,
                                        lockdownEndMinutes % 60,
                                        true
                                    ).show()
                                },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        text = "เวลาจบ",
                                        color = TextSecondary,
                                        fontSize = 11.sp
                                    )
                                    Text(
                                        text = endTimeText,
                                        color = if (isLockdownActiveNow) TextSecondary else Color.White,
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // หัวข้อรายการแอป + ช่องค้นหา
            item {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = if (isHardcoreLocked) {
                        "🔒 แอปที่บล็อกไว้ (${blockedPackages.size} แอป)"
                    } else if (searchQuery.isBlank()) {
                        "🚫 แอปที่บล็อกไว้ (${blockedPackages.size} แอป)"
                    } else {
                        "🔍 ผลการค้นหา (${displayedApps.size} แอป)"
                    },
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("ค้นหาแอป เช่น YouTube, TikTok...", color = TextSecondary) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Text(
                                    text = "✕",
                                    color = TextSecondary,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // แสดงข้อความเมื่อไม่มีรายการที่จะแสดง
            if (!isLoadingApps && displayedApps.isEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = CardDark),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = if (searchQuery.isBlank()) {
                                "พิมพ์ชื่อแอปด้านบนเพื่อค้นหาและเพิ่มเข้ารายการบล็อก"
                            } else {
                                "ไม่พบแอปที่ค้นหา"
                            },
                            color = TextSecondary,
                            fontSize = 14.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 24.dp)
                        )
                    }
                }
            }

            // รายการแอปพร้อมไอคอนจริงขนาด 40.dp มุมโค้งมน
            items(displayedApps, key = { it.packageName }) { app ->
                val isBlocked = blockedPackages.contains(app.packageName)
                val cachedIcon = appIconCache[app.packageName]

                LaunchedEffect(app.packageName) {
                    if (appIconCache[app.packageName] == null) {
                        val loadedBitmap = withContext(Dispatchers.IO) {
                            runCatching {
                                app.resolveInfo
                                    .loadIcon(context.packageManager)
                                    .toBitmap(width = iconSizePx, height = iconSizePx)
                                    .asImageBitmap()
                            }.getOrNull()
                        }
                        if (loadedBitmap != null) {
                            appIconCache[app.packageName] = loadedBitmap
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(CardDark, RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (cachedIcon != null) {
                        Image(
                            bitmap = cachedIcon,
                            contentDescription = app.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(10.dp))
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(SurfaceItem)
                        )
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = app.name,
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (isBlocked) "เปิดบล็อกอยู่" else app.packageName,
                            color = if (isBlocked) GreenAccent else TextSecondary,
                            fontSize = 12.sp
                        )
                    }

                    Switch(
                        enabled = !isHardcoreLocked,
                        checked = isBlocked,
                        onCheckedChange = { checked ->
                            val updated = if (checked) {
                                blockedPackages + app.packageName
                            } else {
                                blockedPackages - app.packageName
                            }
                            blockedPackages = updated
                            prefs.edit {
                                putStringSet(
                                    FocusBlockAccessibilityService.KEY_BLOCKED_PACKAGES,
                                    updated
                                )
                            }
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = GreenAccent
                        )
                    )
                }
            }
        }
    }

    if (isAlarming) {
        FocusCompleteAlarmDialog(
            onStopAlarm = {
                isAlarming = false
                FocusTimerService.stopAlarm(context)
            }
        )
    }

    if (showCustomDurationDialog && !isRunning) {
        CustomDurationDialog(
            initialTotalSeconds = totalSeconds,
            onDismiss = { showCustomDurationDialog = false },
            onConfirm = { newSeconds ->
                isRunning = false
                focusEndTime = 0L
                totalSeconds = newSeconds
                remainingSeconds = newSeconds
                prefs.edit {
                    putBoolean(FocusBlockAccessibilityService.KEY_IS_FOCUSING, false)
                    putLong(FocusBlockAccessibilityService.KEY_FOCUS_END_TIME, 0L)
                    putInt(KEY_FOCUS_TOTAL_SECONDS, newSeconds)
                    putInt(KEY_LAST_DURATION_SECONDS, newSeconds)
                }
                FocusTimerService.stop(context)
                showCustomDurationDialog = false
            }
        )
    }
}

@Composable
private fun FocusCompleteAlarmDialog(
    onStopAlarm: () -> Unit
) {
    Dialog(
        onDismissRequest = { /* บังคับให้กดปุ่มหยุดสั่นเพื่อป้องกันการเผลอแตะปิด */ },
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false
        )
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = CardDark),
            border = BorderStroke(1.5.dp, GreenAccent),
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = "🎉",
                    fontSize = 48.sp
                )
                Text(
                    text = "โฟกัสครบเวลาแล้ว!",
                    color = GreenAccent,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = "เยี่ยมมาก! ระบบได้ปลดล็อกแอปให้เรียบร้อยแล้ว\nกดปุ่มด้านล่างเพื่อหยุดการสั่นและปิดแจ้งเตือน",
                    color = TextSecondary,
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(4.dp))
                Button(
                    onClick = onStopAlarm,
                    colors = ButtonDefaults.buttonColors(containerColor = RedAccent),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                ) {
                    Text(
                        text = "🔕 หยุดสั่น / ปิดแจ้งเตือน",
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun CustomDurationDialog(
    initialTotalSeconds: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit
) {
    val maxHours = 12
    val maxTotalMinutes = maxHours * 60 + 59

    val initialHours = (initialTotalSeconds / 3600).coerceIn(0, maxHours)
    val initialMinutes = ((initialTotalSeconds % 3600) / 60).coerceIn(0, 59)

    var hoursText by remember { mutableStateOf(initialHours.toString()) }
    var minutesText by remember { mutableStateOf(initialMinutes.toString()) }

    val hoursValue = hoursText.toIntOrNull()?.coerceIn(0, maxHours) ?: 0
    val minutesValue = minutesText.toIntOrNull()?.coerceIn(0, 59) ?: 0
    val totalMinutes = hoursValue * 60 + minutesValue
    val isValid = totalMinutes >= 1

    fun setDurationMinutes(newTotalMinutes: Int) {
        val clamped = newTotalMinutes.coerceIn(0, maxTotalMinutes)
        hoursText = (clamped / 60).toString()
        minutesText = (clamped % 60).toString()
    }

    Dialog(onDismissRequest = onDismiss) {
        Card(
            colors = CardDefaults.cardColors(containerColor = CardDark),
            border = BorderStroke(1.dp, PurpleAccent.copy(alpha = 0.5f)),
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "⏱ ตั้งระยะเวลาโฟกัสเอง",
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "กำหนดชั่วโมง (0–12) และนาที (0–59) ได้ตามต้องการ",
                        color = TextSecondary,
                        fontSize = 12.sp
                    )
                }

                // ช่องปรับชั่วโมงและนาที (มีปุ่ม - / + และช่องพิมพ์ตัวเลข)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    DurationStepperField(
                        label = "ชั่วโมง (0–12)",
                        valueText = hoursText,
                        onValueChange = { input ->
                            val digits = input.filter { it.isDigit() }.take(2)
                            hoursText = if (digits.isEmpty()) {
                                ""
                            } else {
                                digits.toInt().coerceIn(0, maxHours).toString()
                            }
                        },
                        onDecrement = {
                            hoursText = (hoursValue - 1).coerceAtLeast(0).toString()
                        },
                        onIncrement = {
                            hoursText = (hoursValue + 1).coerceAtMost(maxHours).toString()
                        },
                        modifier = Modifier.weight(1f)
                    )

                    DurationStepperField(
                        label = "นาที (0–59)",
                        valueText = minutesText,
                        onValueChange = { input ->
                            val digits = input.filter { it.isDigit() }.take(2)
                            minutesText = if (digits.isEmpty()) {
                                ""
                            } else {
                                digits.toInt().coerceIn(0, 59).toString()
                            }
                        },
                        onDecrement = {
                            minutesText = (minutesValue - 1).coerceAtLeast(0).toString()
                        },
                        onIncrement = {
                            minutesText = (minutesValue + 1).coerceAtMost(59).toString()
                        },
                        modifier = Modifier.weight(1f)
                    )
                }

                // ปุ่มลัดเพิ่มเวลาและปุ่มล้างค่า
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "เพิ่มเวลาแบบรวดเร็ว",
                        color = TextSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        listOf(
                            "+5น." to 5,
                            "+15น." to 15,
                            "+30น." to 30,
                            "+1ชม." to 60
                        ).forEach { (label, addMinutes) ->
                            FilledTonalButton(
                                onClick = { setDurationMinutes(totalMinutes + addMinutes) },
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = SurfaceItem,
                                    contentColor = Color.White
                                ),
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = label,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }

                    OutlinedButton(
                        onClick = { setDurationMinutes(0) },
                        border = BorderStroke(1.dp, TextSecondary.copy(alpha = 0.4f)),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "↺ ล้างค่า (0 ชม. 0 น.)",
                            color = TextSecondary,
                            fontSize = 13.sp
                        )
                    }
                }

                // สรุประยะเวลา / แจ้งเตือน Validation
                Surface(
                    color = if (isValid) {
                        PurpleAccent.copy(alpha = 0.16f)
                    } else {
                        OrangeAccent.copy(alpha = 0.16f)
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val summaryText = if (!isValid) {
                        "⚠️ กรุณากำหนดเวลาอย่างน้อย 1 นาที"
                    } else {
                        val formatted = FocusTimerService.formatFocusDuration(totalMinutes * 60)
                        val detail = buildString {
                            if (hoursValue > 0) append("$hoursValue ชม. ")
                            if (minutesValue > 0 || hoursValue == 0) append("$minutesValue นาที")
                        }.trim()
                        "ระยะเวลาที่เลือก: $detail ($formatted)"
                    }
                    Text(
                        text = summaryText,
                        color = if (isValid) Color.White else OrangeAccent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    )
                }

                // ปุ่มยกเลิก / ตกลง
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("ยกเลิก", color = Color.White)
                    }
                    Button(
                        enabled = isValid,
                        onClick = { onConfirm(totalMinutes * 60) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = PurpleAccent,
                            disabledContainerColor = SurfaceItem,
                            disabledContentColor = TextSecondary
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("ตกลง", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun DurationStepperField(
    label: String,
    valueText: String,
    onValueChange: (String) -> Unit,
    onDecrement: () -> Unit,
    onIncrement: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier
            .background(SurfaceItem, RoundedCornerShape(16.dp))
            .padding(10.dp)
    ) {
        Text(
            text = label,
            color = TextSecondary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium
        )
        OutlinedTextField(
            value = valueText,
            onValueChange = onValueChange,
            placeholder = {
                Text(
                    text = "0",
                    color = TextSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            textStyle = LocalTextStyle.current.copy(
                color = Color.White,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            ),
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            FilledTonalButton(
                onClick = onDecrement,
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = CardDark,
                    contentColor = Color.White
                ),
                contentPadding = PaddingValues(0.dp),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(36.dp)
            ) {
                Text("−", fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
            FilledTonalButton(
                onClick = onIncrement,
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = PurpleAccent.copy(alpha = 0.28f),
                    contentColor = Color.White
                ),
                contentPadding = PaddingValues(0.dp),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(36.dp)
            ) {
                Text("+", fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
