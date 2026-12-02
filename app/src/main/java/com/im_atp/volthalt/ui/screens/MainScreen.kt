package com.im_atp.volthalt.ui.screens

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.BatteryFull
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.im_atp.volthalt.AlarmPlayer
import com.im_atp.volthalt.BatteryService
import com.im_atp.volthalt.PreferencesManager
import com.im_atp.volthalt.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// Subscribes to ACTION_BATTERY_CHANGED (a sticky broadcast) and returns the
// current battery level and charging state, updated in real time.
@Composable
private fun rememberBatteryState(): Pair<Int, Boolean> {
    val context = LocalContext.current
    var level by remember { mutableIntStateOf(0) }
    var isCharging by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action != Intent.ACTION_BATTERY_CHANGED) return
                val lvl    = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, 0)
                val scale  = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                level      = (lvl * 100) / scale
                isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                             status == BatteryManager.BATTERY_STATUS_FULL
            }
        }
        context.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        onDispose { context.unregisterReceiver(receiver) }
    }

    return Pair(level, isCharging)
}

// Copies the installed APK into the external cache dir and fires an ACTION_SEND
// chooser so the user can share it with any app that accepts APK files.
private suspend fun shareApk(context: Context) = withContext(Dispatchers.IO) {
    try {
        val sourceApk = File(context.applicationInfo.sourceDir)
        val destDir   = File(context.externalCacheDir ?: context.cacheDir, "share").apply { mkdirs() }
        val destApk   = File(destDir, "${context.getString(R.string.app_name)}.apk")

        sourceApk.copyTo(destApk, overwrite = true)

        val apkUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            destApk
        )

        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/vnd.android.package-archive"
            putExtra(Intent.EXTRA_STREAM, apkUri)
            putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.app_name))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        context.startActivity(
            Intent.createChooser(shareIntent, "Share ${context.getString(R.string.app_name)} APK")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    } catch (e: Exception) {
        e.printStackTrace()
    }
}

private enum class PreviewAlarmType { MAX, LOW }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    preferencesManager: PreferencesManager,
    onNavigateToSettings: () -> Unit,
    onNavigateToSetup: () -> Unit = {}
) {
    val coroutineScope = rememberCoroutineScope()
    val context        = LocalContext.current

    // isIgnoringBatteryOptimizations makes a binder call, so we memoize the
    // result and only re-check it when the context changes.
    val isBatteryOptimizationDisabled = remember(context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            pm.isIgnoringBatteryOptimizations(context.packageName)
        } else {
            true
        }
    }

    val maxEnabled by preferencesManager.alarmEnabledFlow.collectAsState(initial = false)
    val maxTarget  by preferencesManager.targetPercentageFlow.collectAsState(initial = 80)
    val lowEnabled by preferencesManager.lowAlarmEnabledFlow.collectAsState(initial = false)
    val lowTarget  by preferencesManager.lowTargetPercentageFlow.collectAsState(initial = 20)

    val (batteryLevel, isCharging) = rememberBatteryState()

    var showPreviewSheet by remember { mutableStateOf(false) }
    var previewingType   by remember { mutableStateOf<PreviewAlarmType?>(null) }
    val previewPlayer    = remember { AlarmPlayer(context) }

    DisposableEffect(Unit) {
        onDispose { previewPlayer.stop() }
    }

    fun startPreview(type: PreviewAlarmType) {
        previewingType = type
        coroutineScope.launch(Dispatchers.IO) {
            if (type == PreviewAlarmType.MAX) {
                val soundType   = preferencesManager.maxSoundTypeFlow.first()
                val vibration   = preferencesManager.vibrationEnabledFlow.first()
                val volume      = preferencesManager.alarmVolumeFlow.first()
                if (soundType == "tts") {
                    previewPlayer.playTts(preferencesManager.maxTtsTextFlow.first(), vibration, volume)
                } else {
                    previewPlayer.play(preferencesManager.ringtoneUriFlow.first(), vibration, volume)
                }
            } else {
                val soundType   = preferencesManager.lowSoundTypeFlow.first()
                val vibration   = preferencesManager.lowVibrationEnabledFlow.first()
                val volume      = preferencesManager.lowAlarmVolumeFlow.first()
                if (soundType == "tts") {
                    previewPlayer.playTts(preferencesManager.lowTtsTextFlow.first(), vibration, volume)
                } else {
                    previewPlayer.play(preferencesManager.lowRingtoneUriFlow.first(), vibration, volume)
                }
            }

            delay(5000L)
            previewPlayer.stop()
            withContext(Dispatchers.Main) {
                previewingType   = null
                showPreviewSheet = false
            }
        }
    }

    fun stopPreview() {
        previewPlayer.stop()
        previewingType   = null
        showPreviewSheet = false
    }

    if (showPreviewSheet) {
        ModalBottomSheet(
            onDismissRequest = { stopPreview() },
            sheetState    = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface,
            shape         = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        ) {
            PreviewAlarmSheetContent(
                previewingType = previewingType,
                onPreviewMax   = { startPreview(PreviewAlarmType.MAX) },
                onPreviewLow   = { startPreview(PreviewAlarmType.LOW) },
                onStop         = { stopPreview() }
            )
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(stringResource(R.string.app_name), fontWeight = FontWeight.ExtraBold, fontSize = 21.sp, letterSpacing = (-0.4).sp)
                        Text("SMART CHARGING COMPANION", fontWeight = FontWeight.Bold, fontSize = 9.sp, letterSpacing = 1.35.sp, color = MaterialTheme.colorScheme.primary)
                    }
                },
                actions = {
                    IconButton(onClick = { coroutineScope.launch { shareApk(context) } }) {
                        Icon(
                            Icons.Default.Share,
                            contentDescription = "Share APK",
                            tint = MaterialTheme.colorScheme.onBackground
                        )
                    }
                    IconButton(onClick = onNavigateToSettings) {
                        Icon(
                            Icons.Default.Settings,
                            contentDescription = "Settings",
                            tint = MaterialTheme.colorScheme.onBackground
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Warn the user if battery optimization is still enabled, since that
            // can delay or kill background alarms on aggressive OEM ROMs.
            AnimatedVisibility(visible = !isBatteryOptimizationDisabled) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape    = RoundedCornerShape(16.dp),
                    color    = MaterialTheme.colorScheme.surface,
                    border   = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        Color(0xFFFB923C).copy(alpha = 0.5f)
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .background(Color(0xFFFB923C).copy(alpha = 0.15f), RoundedCornerShape(10.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Default.BatteryAlert,
                                contentDescription = null,
                                tint     = Color(0xFFFB923C),
                                modifier = Modifier.size(22.dp)
                            )
                        }

                        Spacer(Modifier.width(12.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Optimization Recommended",
                                fontWeight = FontWeight.SemiBold,
                                fontSize   = 14.sp,
                                color      = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                "Grant permissions to ensure background alarms fire on time",
                                fontSize   = 12.sp,
                                lineHeight = 16.sp,
                                color      = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Spacer(Modifier.width(8.dp))

                        TextButton(
                            onClick        = onNavigateToSetup,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text("Fix", fontWeight = FontWeight.Bold, color = Color(0xFFFB923C))
                        }
                    }
                }
            }

            PreviewAlarmButton(
                isPlaying = previewingType != null,
                onClick   = { showPreviewSheet = true }
            )

            BatteryStatusCard(level = batteryLevel, isCharging = isCharging)

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Your alarms", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground)
                    Text("Manage your battery alerts", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(50)) {
                    Text("2 ALERTS", modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp), color = MaterialTheme.colorScheme.onPrimaryContainer, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.7.sp)
                }
            }

            val isDark    = isSystemInDarkTheme()
            val maxAccent = if (isDark) Color(0xFF4ADE80) else Color(0xFF15803D)
            val lowAccent = if (isDark) Color(0xFFFB923C) else Color(0xFFC2410C)

            AlarmCard(
                title          = "Max Battery Alarm",
                description    = "Alert when battery is full while charging",
                icon           = Icons.Default.BatteryChargingFull,
                thresholdLabel = "$maxTarget% threshold",
                isEnabled      = maxEnabled,
                accentColor    = maxAccent,
                onToggle       = { newState ->
                    coroutineScope.launch {
                        preferencesManager.setAlarmEnabled(newState)
                        if (newState) {
                            val intent = Intent(context, BatteryService::class.java)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                                context.startForegroundService(intent)
                            else
                                context.startService(intent)
                        }
                    }
                },
                onClick = onNavigateToSettings
            )

            AlarmCard(
                title          = "Low Battery Alarm",
                description    = "Alert when battery drops below threshold",
                icon           = Icons.Default.BatteryAlert,
                thresholdLabel = "$lowTarget% threshold",
                isEnabled      = lowEnabled,
                accentColor    = lowAccent,
                onToggle       = { newState ->
                    coroutineScope.launch {
                        preferencesManager.setLowAlarmEnabled(newState)
                        if (newState) {
                            val intent = Intent(context, BatteryService::class.java)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                                context.startForegroundService(intent)
                            else
                                context.startService(intent)
                        }
                    }
                },
                onClick = onNavigateToSettings
            )

            Spacer(modifier = Modifier.height(8.dp))

            OutlinedButton(
                onClick  = onNavigateToSettings,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape    = RoundedCornerShape(14.dp),
                colors   = ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.onBackground
                )
            ) {
                Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Configure Alarm Settings", fontWeight = FontWeight.Medium)
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun PreviewAlarmButton(isPlaying: Boolean, onClick: () -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val infiniteTransition = rememberInfiniteTransition(label = "previewPulse")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue  = 1.018f,
        animationSpec = infiniteRepeatable(
            animation  = tween(1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "previewScale"
    )
    val glowAlpha by infiniteTransition.animateFloat(
        initialValue = 0.2f,
        targetValue  = 0.45f,
        animationSpec = infiniteRepeatable(
            animation  = tween(1000, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "glowAlpha"
    )

    val targetScale = when {
        isPressed -> 0.98f
        isPlaying -> pulseScale
        else      -> 1f
    }
    val animatedScale by animateFloatAsState(
        targetValue   = targetScale,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label         = "buttonScale"
    )

    val accentColor     = MaterialTheme.colorScheme.primary
    val buttonGradient  = if (isPlaying) {
        Brush.linearGradient(listOf(Color(0xFF4F46E5).copy(alpha = 0.85f), Color(0xFF7C3AED).copy(alpha = 0.85f)))
    } else {
        Brush.linearGradient(listOf(accentColor.copy(alpha = 0.18f), Color(0xFFA78BFA).copy(alpha = 0.12f)))
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .scale(animatedScale)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick),
        shape     = RoundedCornerShape(20.dp),
        colors    = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border    = androidx.compose.foundation.BorderStroke(
            1.dp,
            if (isPlaying) accentColor else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
        ),
        elevation = CardDefaults.cardElevation(0.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(buttonGradient)
                .padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier          = Modifier.fillMaxWidth()
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (isPlaying) {
                        Box(
                            modifier = Modifier
                                .size(60.dp)
                                .background(Color.White.copy(alpha = glowAlpha), CircleShape)
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .background(
                                if (isPlaying) Color.White.copy(alpha = 0.25f)
                                else accentColor.copy(alpha = 0.18f),
                                RoundedCornerShape(14.dp)
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Default.Stop else Icons.Default.PlayArrow,
                            contentDescription = null,
                            tint     = if (isPlaying) Color.White else accentColor,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }

                Spacer(Modifier.width(16.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text       = if (isPlaying) "Preview Playing…" else "Preview Alarm",
                        fontWeight = FontWeight.SemiBold,
                        fontSize   = 16.sp,
                        color      = if (isPlaying) Color.White else MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text  = if (isPlaying) "Tap to stop · auto-stops in 5s" else "Test how your alarm will sound",
                        fontSize = 12.sp,
                        color = if (isPlaying)
                            Color.White.copy(alpha = 0.75f)
                        else
                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
                    )
                }

                Spacer(Modifier.width(8.dp))

                AnimatedVisibility(
                    visible = isPlaying,
                    enter   = fadeIn() + scaleIn(),
                    exit    = fadeOut() + scaleOut()
                ) {
                    CircularProgressIndicator(
                        modifier    = Modifier.size(22.dp),
                        color       = Color.White,
                        strokeWidth = 2.5.dp
                    )
                }
            }
        }
    }
}

@Composable
private fun PreviewAlarmSheetContent(
    previewingType: PreviewAlarmType?,
    onPreviewMax: () -> Unit,
    onPreviewLow: () -> Unit,
    onStop: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .padding(bottom = 36.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .width(40.dp)
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(MaterialTheme.colorScheme.outlineVariant)
        )

        Spacer(Modifier.height(20.dp))

        Text(
            text       = "Preview Alarm",
            fontWeight = FontWeight.Bold,
            fontSize   = 20.sp,
            color      = MaterialTheme.colorScheme.onSurface
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text       = "Choose which alarm you want to preview.\nPlays for 5 seconds using your saved settings.",
            fontSize   = 13.sp,
            color      = MaterialTheme.colorScheme.onSurfaceVariant,
            lineHeight = 19.sp,
            modifier   = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(24.dp))

        PreviewOptionCard(
            title       = "Max Battery Alarm",
            description = "Fires when battery hits the charge threshold",
            icon        = Icons.Default.BatteryChargingFull,
            accentColor = Color(0xFF4ADE80),
            isActive    = previewingType == PreviewAlarmType.MAX,
            onClick     = { if (previewingType == null) onPreviewMax() }
        )

        Spacer(Modifier.height(12.dp))

        PreviewOptionCard(
            title       = "Low Battery Alarm",
            description = "Fires when battery drops below threshold",
            icon        = Icons.Default.BatteryAlert,
            accentColor = Color(0xFFFB923C),
            isActive    = previewingType == PreviewAlarmType.LOW,
            onClick     = { if (previewingType == null) onPreviewLow() }
        )

        AnimatedVisibility(
            visible = previewingType != null,
            enter   = fadeIn(tween(200)) + scaleIn(tween(200)),
            exit    = fadeOut(tween(200)) + scaleOut(tween(200))
        ) {
            Column {
                Spacer(Modifier.height(20.dp))
                Button(
                    onClick  = onStop,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    shape    = RoundedCornerShape(16.dp),
                    colors   = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor   = MaterialTheme.colorScheme.onErrorContainer
                    )
                ) {
                    Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Stop Preview", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                }
            }
        }
    }
}

@Composable
private fun PreviewOptionCard(
    title: String,
    description: String,
    icon: ImageVector,
    accentColor: Color,
    isActive: Boolean,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val infiniteTransition = rememberInfiniteTransition(label = "optionPulse")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue  = if (isActive) 1.01f else 1f,
        animationSpec = infiniteRepeatable(
            animation  = tween(1000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "optionScale"
    )
    val animatedScale by animateFloatAsState(
        targetValue   = if (isPressed) 0.985f else pulseScale,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label         = "optionScale"
    )
    val bgAlpha by animateFloatAsState(
        targetValue   = if (isActive) 0.16f else 0.06f,
        animationSpec = tween(300),
        label         = "bgAlpha"
    )

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .scale(animatedScale)
            .clickable(
                interactionSource = interactionSource,
                indication        = null,
                enabled           = !isActive,
                onClick           = onClick
            ),
        shape  = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            if (isActive) accentColor.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
        ),
        elevation = CardDefaults.cardElevation(0.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(accentColor.copy(alpha = bgAlpha))
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .background(accentColor.copy(alpha = 0.18f), RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(imageVector = icon, contentDescription = null, tint = accentColor, modifier = Modifier.size(24.dp))
            }

            Spacer(Modifier.width(16.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text       = title,
                    fontWeight = FontWeight.SemiBold,
                    fontSize   = 15.sp,
                    color      = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text  = description,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
                )
            }

            Spacer(Modifier.width(8.dp))

            if (isActive) {
                CircularProgressIndicator(
                    modifier    = Modifier.size(20.dp),
                    color       = accentColor,
                    strokeWidth = 2.dp
                )
            } else {
                Icon(
                    Icons.Default.PlayArrow,
                    contentDescription = "Play",
                    tint     = accentColor.copy(alpha = 0.7f),
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

@Composable
private fun BatteryStatusCard(level: Int, isCharging: Boolean) {
    val isDark = isSystemInDarkTheme()
    val batteryColor = when {
        level >= 70 -> if (isDark) Color(0xFF72E3C2) else Color(0xFF087F70)
        level >= 30 -> if (isDark) Color(0xFFFFC66D) else Color(0xFFB7791F)
        else -> if (isDark) Color(0xFFFF8585) else Color(0xFFCF4545)
    }
    val animatedProgress by animateFloatAsState(
        targetValue = level.coerceIn(0, 100) / 100f,
        animationSpec = tween(900, easing = FastOutSlowInEasing),
        label = "batteryProgress"
    )
    val pulseTransition = rememberInfiniteTransition(label = "chargingPulse")
    val pulse by pulseTransition.animateFloat(
        initialValue = 0.96f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1100, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "chargingPulseScale"
    )
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Brush.linearGradient(listOf(batteryColor.copy(alpha = if (isDark) 0.20f else 0.10f), MaterialTheme.colorScheme.surface)))
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("BATTERY OVERVIEW", fontSize = 10.sp, letterSpacing = 1.5.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Live battery level", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                }
                Surface(color = if (isCharging) batteryColor.copy(alpha = 0.15f) else MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(50)) {
                    Row(Modifier.padding(horizontal = 11.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(if (isCharging) batteryColor else MaterialTheme.colorScheme.onSurfaceVariant))
                        Text(if (isCharging) "CHARGING" else "ON BATTERY", fontSize = 9.sp, letterSpacing = 0.6.sp, fontWeight = FontWeight.Bold, color = if (isCharging) batteryColor else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                Box(Modifier.size(124.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(progress = { 1f }, modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceVariant, strokeWidth = 9.dp)
                    CircularProgressIndicator(progress = { animatedProgress }, modifier = Modifier.fillMaxSize().scale(if (isCharging) pulse else 1f), color = batteryColor, strokeWidth = 9.dp, trackColor = Color.Transparent)
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("$level%", fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-1.2).sp, color = MaterialTheme.colorScheme.onSurface)
                        Icon(if (isCharging) Icons.Default.BatteryChargingFull else Icons.Default.BatteryFull, contentDescription = null, tint = batteryColor, modifier = Modifier.size(20.dp))
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (isCharging) "Power connected" else "Charger disconnected", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                    Text(if (isCharging) "VoltHalt is reading your current battery level." else "Connect your charger to start charging.", style = MaterialTheme.typography.bodySmall, lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Surface(color = batteryColor.copy(alpha = 0.12f), shape = RoundedCornerShape(10.dp)) {
                        Text(if (level >= 80) "High charge" else if (level >= 30) "Good level" else "Low level", modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp), color = batteryColor, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            LinearProgressIndicator(progress = { animatedProgress }, modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)), color = batteryColor, trackColor = MaterialTheme.colorScheme.surfaceVariant)
        }
    }
}

@Composable
private fun BatteryBar(level: Int, color: Color) {
    val segments       = 5
    val filledSegments = ((level / 100f) * segments).toInt().coerceIn(0, segments)
    Column(
        verticalArrangement  = Arrangement.spacedBy(4.dp),
        horizontalAlignment  = Alignment.CenterHorizontally
    ) {
        repeat(segments) { index ->
            val filled = (segments - 1 - index) < filledSegments
            val segmentAlpha by animateFloatAsState(
                targetValue = if (filled) 1f else 0.16f,
                animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing),
                label = "batterySegmentAlpha"
            )
            Box(
                modifier = Modifier
                    .width(12.dp)
                    .height(10.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(color.copy(alpha = segmentAlpha))
            )
        }
    }
}

@Composable
private fun AlarmCard(
    title: String,
    description: String,
    icon: ImageVector,
    thresholdLabel: String,
    isEnabled: Boolean,
    accentColor: Color,
    onToggle: (Boolean) -> Unit,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val animatedScale by animateFloatAsState(
        targetValue   = if (isPressed) 0.985f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label         = "cardScale"
    )

    val animatedBg by animateColorAsState(
        targetValue   = if (isEnabled) accentColor.copy(alpha = 0.08f) else MaterialTheme.colorScheme.surface,
        animationSpec = tween(300, easing = FastOutSlowInEasing),
        label         = "cardBg"
    )
    val animatedAccent by animateColorAsState(
        targetValue   = if (isEnabled) accentColor else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
        animationSpec = tween(300, easing = FastOutSlowInEasing),
        label         = "accent"
    )

    Card(
        modifier  = Modifier
            .fillMaxWidth()
            .scale(animatedScale)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick),
        shape     = RoundedCornerShape(20.dp),
        colors    = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border    = androidx.compose.foundation.BorderStroke(
            1.dp,
            if (isEnabled) animatedAccent.copy(alpha = 0.35f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
        ),
        elevation = CardDefaults.cardElevation(0.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(animatedBg)
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .background(animatedAccent.copy(alpha = 0.15f), RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint     = animatedAccent,
                    modifier = Modifier.size(26.dp)
                )
            }

            Spacer(Modifier.width(16.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text       = title,
                    fontWeight = FontWeight.SemiBold,
                    fontSize   = 16.sp,
                    color      = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text     = description,
                    fontSize = 12.sp,
                    color    = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
                )
                Spacer(Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(animatedAccent.copy(alpha = 0.14f))
                        .padding(horizontal = 10.dp, vertical = 3.dp)
                ) {
                    Text(
                        text       = thresholdLabel,
                        fontSize   = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color      = animatedAccent
                    )
                }
            }

            Spacer(Modifier.width(12.dp))

            Switch(
                checked        = isEnabled,
                onCheckedChange = onToggle,
                colors = SwitchDefaults.colors(
                    checkedThumbColor   = Color.White,
                    checkedTrackColor   = accentColor,
                    uncheckedThumbColor = MaterialTheme.colorScheme.outline,
                    uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant
                )
            )
        }
    }
}
