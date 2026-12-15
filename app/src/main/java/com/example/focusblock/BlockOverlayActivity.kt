package com.example.focusblock

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val OverlayBgDark = Color(0xFF0F111A)
private val OverlayCardDark = Color(0xFF1A1D2B)
private val OverlaySurfaceItem = Color(0xFF232738)
private val OverlayPurpleAccent = Color(0xFF7C5CFF)
private val OverlayGreenAccent = Color(0xFF22C55E)
private val OverlayOrangeAccent = Color(0xFFF59E0B)
private val OverlayRedAccent = Color(0xFFEF4444)
private val OverlayTextSecondary = Color(0xFF9CA3AF)

private val MOTIVATIONAL_QUOTES = listOf(
    "อีกนิดเดียวก็จะครบเวลาแล้ว ฮึบหน่อย!",
    "ฟีดรอได้ แต่เป้าหมายรอไม่ได้",
    "วางมือแป๊บเดียว เดี๋ยวก็ได้พักแล้ว",
    "วินัยตอนนี้ คืออิสระในอนาคต กลับไปลุยต่อ!",
    "อย่าให้ไม่กี่นาทีในหน้าจอ ขโมยความภูมิใจทั้งวันของคุณ",
    "หายใจเข้าลึกๆ แล้วกลับไปโฟกัสกับสิ่งสำคัญตรงหน้า"
)

private data class BlockOverlayPayload(
    val packageName: String,
    val appName: String,
    val attemptCount: Int,
    val blockReason: String,
    val quote: String
)

class BlockOverlayActivity : ComponentActivity() {

    private var payloadState by mutableStateOf<BlockOverlayPayload?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        payloadState = parsePayload(intent)

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = OverlayBgDark,
                    surface = OverlayCardDark,
                    primary = OverlayPurpleAccent
                )
            ) {
                val payload = payloadState ?: parsePayload(intent)
                BackHandler(enabled = true) {
                    goHomeAndFinish()
                }
                BlockOverlayScreen(
                    payload = payload,
                    onGoHome = { goHomeAndFinish() }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        payloadState = parsePayload(intent)
    }

    private fun parsePayload(intent: Intent?): BlockOverlayPayload {
        val blockedPkg = intent?.getStringExtra(EXTRA_BLOCKED_PACKAGE_NAME).orEmpty()
        val blockedAppName = intent?.getStringExtra(EXTRA_BLOCKED_APP_NAME)
            ?.takeIf { it.isNotBlank() }
            ?: blockedPkg.ifBlank { "แอปนี้" }
        val attemptCount = intent?.getIntExtra(EXTRA_ATTEMPT_COUNT, 1)?.coerceAtLeast(1) ?: 1
        val blockReason = intent?.getStringExtra(EXTRA_BLOCK_REASON) ?: REASON_FOCUS
        val quote = MOTIVATIONAL_QUOTES.random()

        return BlockOverlayPayload(
            packageName = blockedPkg,
            appName = blockedAppName,
            attemptCount = attemptCount,
            blockReason = blockReason,
            quote = quote
        )
    }

    private fun goHomeAndFinish() {
        val homeIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        startActivity(homeIntent)
        finish()
    }

    companion object {
        const val EXTRA_BLOCKED_PACKAGE_NAME = "blocked_package_name"
        const val EXTRA_BLOCKED_APP_NAME = "blocked_app_name"
        const val EXTRA_ATTEMPT_COUNT = "attempt_count"
        const val EXTRA_BLOCK_REASON = "block_reason"

        const val REASON_FOCUS = "focus"
        const val REASON_LOCKDOWN = "lockdown"
    }
}

@Composable
private fun BlockOverlayScreen(
    payload: BlockOverlayPayload,
    onGoHome: () -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val prefs = remember {
        context.getSharedPreferences(
            FocusBlockAccessibilityService.PREFS_NAME,
            ComponentActivity.MODE_PRIVATE
        )
    }

    val isLockdown = payload.blockReason == BlockOverlayActivity.REASON_LOCKDOWN
    val isHardcore = remember(payload) {
        prefs.getBoolean(FocusBlockAccessibilityService.KEY_IS_HARDCORE_MODE, false)
    }
    val accentColor = when {
        isLockdown || isHardcore -> OverlayRedAccent
        else -> OverlayPurpleAccent
    }

    // โหลดไอคอนจริงของแอปที่ถูกบล็อกแบบ Asynchronous
    val iconSizePx = remember(density) { with(density) { 72.dp.roundToPx() } }
    var appIcon by remember(payload.packageName) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(payload.packageName) {
        if (payload.packageName.isNotBlank()) {
            appIcon = withContext(Dispatchers.IO) {
                runCatching {
                    context.packageManager
                        .getApplicationIcon(payload.packageName)
                        .toBitmap(width = iconSizePx, height = iconSizePx)
                        .asImageBitmap()
                }.getOrNull()
            }
        }
    }

    // เวลาที่เหลือแบบเรียลไทม์ (โหมดโฟกัส) หรือเวลาปลดล็อก (โหมด Lockdown)
    var focusRemainingSeconds by remember(payload) { mutableIntStateOf(0) }
    var lockdownEndTimeText by remember(payload) {
        val endMinutes = prefs.getInt(
            FocusBlockAccessibilityService.KEY_LOCKDOWN_END_MINUTES,
            FocusBlockAccessibilityService.DEFAULT_LOCKDOWN_END_MINUTES
        )
        mutableStateOf(FocusBlockAccessibilityService.formatMinutesAsTime(endMinutes))
    }

    LaunchedEffect(payload) {
        if (isLockdown) {
            val endMinutes = prefs.getInt(
                FocusBlockAccessibilityService.KEY_LOCKDOWN_END_MINUTES,
                FocusBlockAccessibilityService.DEFAULT_LOCKDOWN_END_MINUTES
            )
            lockdownEndTimeText = FocusBlockAccessibilityService.formatMinutesAsTime(endMinutes)
        } else {
            while (true) {
                val endTime = prefs.getLong(FocusBlockAccessibilityService.KEY_FOCUS_END_TIME, 0L)
                val remainingMs = endTime - System.currentTimeMillis()
                if (remainingMs <= 0L) {
                    focusRemainingSeconds = 0
                    break
                } else {
                    focusRemainingSeconds = ((remainingMs + 999L) / 1000L).toInt()
                    delay(minOf(250L, remainingMs))
                }
            }
        }
    }

    Surface(
        color = OverlayBgDark,
        modifier = Modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // ป้ายโหมดด้านบน
            Surface(
                color = accentColor.copy(alpha = 0.16f),
                border = BorderStroke(1.dp, accentColor.copy(alpha = 0.7f)),
                shape = RoundedCornerShape(20.dp)
            ) {
                Text(
                    text = when {
                        isLockdown -> "🔒 Lockdown Mode กำลังทำงาน"
                        isHardcore -> "🔥 Hardcore Mode กำลังทำงาน"
                        else -> "🎯 FocusBlock กำลังโฟกัสอยู่"
                    },
                    color = accentColor,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }

            // เนื้อหาหลักกลางหน้าจอ
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(18.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                // ไอคอนจริงของแอปที่ถูกบล็อก
                Surface(
                    color = OverlayCardDark,
                    border = BorderStroke(1.5.dp, accentColor.copy(alpha = 0.6f)),
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier.size(92.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.fillMaxSize()
                    ) {
                        val bitmap = appIcon
                        if (bitmap != null) {
                            Image(
                                bitmap = bitmap,
                                contentDescription = payload.appName,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(72.dp)
                                    .clip(RoundedCornerShape(16.dp))
                            )
                        } else {
                            Text(
                                text = "🚫",
                                fontSize = 40.sp
                            )
                        }
                    }
                }

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = payload.appName,
                        color = Color.White,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = "ถูกบล็อกไว้ชั่วคราว",
                        color = OverlayTextSecondary,
                        fontSize = 14.sp
                    )
                }

                // การ์ดแสดงจำนวนครั้งที่เผลอกดวันนี้
                Card(
                    colors = CardDefaults.cardColors(containerColor = OverlayCardDark),
                    border = BorderStroke(1.dp, OverlayOrangeAccent.copy(alpha = 0.55f)),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 16.dp)
                    ) {
                        Text(
                            text = "วันนี้คุณเผลอกดเข้า ${payload.appName} ไปแล้ว ${payload.attemptCount} ครั้ง",
                            color = OverlayOrangeAccent,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = "“${payload.quote}”",
                            color = Color.White.copy(alpha = 0.92f),
                            fontSize = 14.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                }

                // การ์ดแสดงเวลาที่เหลือ หรือเวลาปลดล็อก
                Card(
                    colors = CardDefaults.cardColors(containerColor = OverlaySurfaceItem),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 18.dp, horizontal = 16.dp)
                    ) {
                        Text(
                            text = if (isLockdown) {
                                "ปลดล็อกอัตโนมัติเวลา"
                            } else {
                                "เวลาโฟกัสที่เหลือ"
                            },
                            color = OverlayTextSecondary,
                            fontSize = 13.sp
                        )
                        Text(
                            text = if (isLockdown) {
                                "$lockdownEndTimeText น."
                            } else if (focusRemainingSeconds > 0) {
                                FocusTimerService.formatFocusDuration(focusRemainingSeconds)
                            } else {
                                "ครบเวลาแล้ว!"
                            },
                            color = if (!isLockdown && focusRemainingSeconds == 0) {
                                OverlayGreenAccent
                            } else {
                                Color.White
                            },
                            fontSize = 36.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }

            // ปุ่มหลักกลับหน้าโฮม
            Button(
                onClick = onGoHome,
                colors = ButtonDefaults.buttonColors(containerColor = OverlayPurpleAccent),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
            ) {
                Text(
                    text = "🏠 กลับไปโฟกัสต่อ",
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}
