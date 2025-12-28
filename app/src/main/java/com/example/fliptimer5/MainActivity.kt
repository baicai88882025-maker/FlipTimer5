package com.example.fliptimer5

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.*
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.abs

// --- 数据模型 ---
data class FocusRecord(
    val id: Long = System.currentTimeMillis(),
    val date: String,
    val time: String,
    val taskName: String,
    val taskTarget: String,
    val actualResult: String,
    val thoughts: String,
    val focusSeconds: Int,
    val totalSeconds: Int,
    val focusRatio: Float,
    val tags: List<String>? = emptyList()
)

// --- 前台服务 ---
class FocusService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "FlipTimer::StrongFocusLock")
        wakeLock?.setReferenceCounted(false)
        wakeLock?.acquire()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = NotificationCompat.Builder(this, "focus_channel")
            .setContentTitle("深度专注进行中")
            .setContentText("计时器正在后台运行")
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(1, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, notification)
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        wakeLock?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel("focus_channel", "专注服务", NotificationManager.IMPORTANCE_LOW)
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }
}

// --- 主页面 ---
class MainActivity : ComponentActivity(), SensorEventListener {
    private lateinit var sensorManager: SensorManager
    private var accelerometer: Sensor? = null
    private lateinit var prefs: SharedPreferences
    private val gson = Gson()

    private var isFaceDown by mutableStateOf(false)
    private var isStill by mutableStateOf(false)
    private var secondsElapsed by mutableIntStateOf(0)
    private var totalTimeElapsed by mutableIntStateOf(0)
    private var hasStartedLearning by mutableStateOf(false)
    private var startTimeStr by mutableStateOf("")
    private var currentTab by mutableIntStateOf(0)
    private var showSummaryDialog by mutableStateOf(false)
    private var savedRecords by mutableStateOf(listOf<FocusRecord>())
    private var availableTags by mutableStateOf(listOf<String>())

    private var lastX = 0f; private var lastY = 0f; private var lastZ = 0f
    private val motionThreshold = 0.6f

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        prefs = getSharedPreferences("flip_timer_prefs", Context.MODE_PRIVATE)
        loadRecords()
        loadTags()

        setContent {
            val context = LocalContext.current
            val view = LocalView.current
            val darkTheme = isSystemInDarkTheme()

            SideEffect {
                val window = (context as MainActivity).window
                window.statusBarColor = AndroidColor.TRANSPARENT
                window.navigationBarColor = AndroidColor.TRANSPARENT
                WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !darkTheme
                WindowCompat.getInsetsController(window, view).isAppearanceLightNavigationBars = !darkTheme
            }

            var showPermissionGuide by remember { mutableStateOf(false) }

            LaunchedEffect(Unit) {
                val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
                val needsBatteryOptimized = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    !pm.isIgnoringBatteryOptimizations(context.packageName)
                } else false

                val hasNotificationPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
                } else true

                if (needsBatteryOptimized || !hasNotificationPermission) {
                    showPermissionGuide = true
                }
            }

            MaterialTheme {
                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    bottomBar = {
                        NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.95f)) {
                            NavigationBarItem(selected = currentTab == 0, onClick = { currentTab = 0 }, icon = { Icon(Icons.Default.PlayArrow, "计时") }, label = { Text("计时") })
                            NavigationBarItem(selected = currentTab == 1, onClick = { loadRecords(); currentTab = 1 }, icon = { Icon(Icons.Default.DateRange, "数据") }, label = { Text("数据") })
                        }
                    }
                ) { innerPadding ->
                    Box(modifier = Modifier.padding(bottom = innerPadding.calculateBottomPadding())) {
                        if (currentTab == 0) {
                            TimerScreen(isFaceDown && isStill)
                        } else {
                            HistoryScreen(
                                records = savedRecords,
                                topPadding = innerPadding.calculateTopPadding(),
                                availableTags = availableTags,
                                onUpdateRecords = { updateRecordsList(it) }
                            )
                        }

                        if (showPermissionGuide) PermissionGuideDialog(onDismiss = { showPermissionGuide = false })
                        if (showSummaryDialog) {
                            SummaryDialogContent(
                                availableTags = availableTags,
                                onCancel = { showSummaryDialog = false },
                                onDiscard = { resetAllData(); stopFocusService(); showSummaryDialog = false },
                                onSave = { n, t, r, th, tags ->
                                    saveRecord(n, t, r, th, tags)
                                    resetAllData(); stopFocusService(); showSummaryDialog = false
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    @Composable
    fun PermissionGuideDialog(onDismiss: () -> Unit) {
        val context = LocalContext.current
        val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { _ -> }

        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("后台运行设置指引", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("请确保开启以下设置以防止后台计时停止：", fontSize = 14.sp)
                    Text("1. 开启“允许完全后台行为”\n2. 授予通知权限（用于前台服务）", fontSize = 13.sp, color = Color.Gray)
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    openAppSettings(context)
                    onDismiss()
                }) { Text("去设置") }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text("知道了") } }
        )
    }

    private fun openAppSettings(context: Context) {
        try {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:${context.packageName}")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            context.startActivity(Intent(Settings.ACTION_SETTINGS).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK })
        }
    }

    private fun loadRecords() {
        val json = prefs.getString("records", "[]")
        val type = object : TypeToken<List<FocusRecord>>() {}.type
        savedRecords = gson.fromJson(json, type) ?: emptyList()
    }

    private fun loadTags() {
        val json = prefs.getString("available_tags", "[]")
        val type = object : TypeToken<List<String>>() {}.type
        val list: List<String> = gson.fromJson(json, type) ?: emptyList()
        availableTags = list.filter { it != "其他" && it != "暂无" }
    }

    private fun saveTags(newList: List<String>) {
        val filtered = newList.filter { it != "其他" && it != "暂无" && it.isNotBlank() }
        prefs.edit().putString("available_tags", gson.toJson(filtered)).apply()
        availableTags = filtered
    }

    private fun saveRecord(name: String, target: String, result: String, note: String, tags: List<String>) {
        val sdfDate = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
        val newRecord = FocusRecord(
            date = sdfDate.format(Date()),
            time = startTimeStr,
            taskName = name, taskTarget = target,
            actualResult = result, thoughts = note, focusSeconds = secondsElapsed, totalSeconds = totalTimeElapsed,
            focusRatio = if (totalTimeElapsed > 0) secondsElapsed.toFloat() / totalTimeElapsed else 0f,
            tags = if (tags.isEmpty()) listOf("暂无") else tags
        )
        updateRecordsList(savedRecords.toMutableList().apply { add(0, newRecord) })
    }

    private fun updateRecordsList(newList: List<FocusRecord>) {
        prefs.edit().putString("records", gson.toJson(newList)).apply()
        savedRecords = newList
    }

    private fun resetAllData() { secondsElapsed = 0; totalTimeElapsed = 0; hasStartedLearning = false; startTimeStr = "" }

    override fun onResume() {
        super.onResume()
        accelerometer?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event == null || showSummaryDialog || currentTab != 0) return
        val z = event.values[2]
        isFaceDown = z < -8.5
        val x = event.values[0]; val y = event.values[1]
        val delta = abs(x - lastX) + abs(y - lastY) + abs(z - lastZ)
        isStill = delta < motionThreshold
        lastX = x; lastY = y; lastZ = z
        if (isFaceDown && isStill && !hasStartedLearning) {
            hasStartedLearning = true
            startTimeStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
            startFocusService()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun startFocusService() {
        val intent = Intent(this, FocusService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
    }

    private fun stopFocusService() { stopService(Intent(this, FocusService::class.java)) }

    @Composable
    fun TimerScreen(isRunning: Boolean) {
        var showManualGuide by remember { mutableStateOf(false) }
        var showTagSettings by remember { mutableStateOf(false) }

        LaunchedEffect(isRunning, showSummaryDialog) { if (isRunning && !showSummaryDialog) { while (true) { delay(1000); secondsElapsed++ } } }
        LaunchedEffect(hasStartedLearning, showSummaryDialog) { if (hasStartedLearning && !showSummaryDialog) { while (hasStartedLearning) { delay(1000); totalTimeElapsed++ } } }

        Box(modifier = Modifier.fillMaxSize()) {
            Row(modifier = Modifier.align(Alignment.TopEnd).padding(top = 40.dp, end = 16.dp)) {
                IconButton(onClick = { showManualGuide = true }) {
                    Icon(Icons.Default.Info, contentDescription = "注意事项", tint = MaterialTheme.colorScheme.primary)
                }
            }

            ExtendedFloatingActionButton(
                onClick = { showTagSettings = true },
                icon = { Icon(Icons.Default.List, "标签") },
                text = { Text("管理标签") },
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 24.dp, bottom = 24.dp),
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
            )

            Column(modifier = Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                @Suppress("DEPRECATION")
                Text(if (!hasStartedLearning) "请扣放手机开始" else if (isRunning) "深度专注中..." else "未专注", style = MaterialTheme.typography.titleMedium, color = if(isRunning) Color(0xFF4CAF50) else Color.Gray)
                Spacer(Modifier.height(20.dp))
                Text(formatTime(secondsElapsed), fontSize = 80.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                Text("累计计时: ${formatTime(totalTimeElapsed)}")
                Spacer(Modifier.height(60.dp))
                Button(onClick = { showSummaryDialog = true }, enabled = hasStartedLearning && !isRunning, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text("结束并保存") }
            }
        }
        if (showManualGuide) PermissionGuideDialog(onDismiss = { showManualGuide = false })
        if (showTagSettings) TagManagementDialog(onDismiss = { showTagSettings = false })
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    fun TagManagementDialog(onDismiss: () -> Unit) {
        var newTagName by remember { mutableStateOf("") }
        var tempTags by remember { mutableStateOf(availableTags) }
        var tagToEdit by remember { mutableStateOf<String?>(null) }
        var editValue by remember { mutableStateOf("") }
        var tagToDelete by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("管理标签", fontWeight = FontWeight.Bold) },
            text = {
                Column(modifier = Modifier.heightIn(max = 400.dp)) {
                    Text("长按现有标签可修改名称", style = MaterialTheme.typography.labelSmall, color = Color.Gray)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = newTagName,
                        onValueChange = { newTagName = it },
                        label = { Text("添加新标签") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    Spacer(Modifier.height(16.dp))
                    LazyColumn(modifier = Modifier.weight(1f)) {
                        item {
                            ListItem(
                                headlineContent = { Text("暂无") },
                                trailingContent = { Icon(Icons.Default.Lock, null, tint = Color.Gray, modifier = Modifier.size(18.dp)) },
                                modifier = Modifier.alpha(0.6f)
                            )
                            HorizontalDivider(modifier = Modifier.alpha(0.5f))
                        }
                        items(tempTags) { tag ->
                            ListItem(
                                headlineContent = { Text(tag) },
                                trailingContent = {
                                    IconButton(onClick = { tagToDelete = tag }) {
                                        Icon(Icons.Default.Delete, "删除", tint = Color.Red)
                                    }
                                },
                                modifier = Modifier.combinedClickable(
                                    onClick = {},
                                    onLongClick = {
                                        tagToEdit = tag
                                        editValue = tag
                                    }
                                )
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val finalTags = if (newTagName.isNotBlank() && newTagName != "暂无" && !tempTags.contains(newTagName.trim())) {
                        tempTags + newTagName.trim()
                    } else tempTags
                    saveTags(finalTags)
                    onDismiss()
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) { Text("关闭") }
            }
        )

        if (tagToDelete != null) {
            AlertDialog(
                onDismissRequest = { tagToDelete = null },
                title = { Text("确认删除标签") },
                text = { Text("确定要删除标签“${tagToDelete}”吗？这也会从所有已绑定的任务记录中移除该标签。") },
                confirmButton = {
                    TextButton(onClick = {
                        val tag = tagToDelete!!
                        val updatedRecords = savedRecords.map { record ->
                            val currentTags = record.tags ?: emptyList()
                            if (currentTags.contains(tag)) {
                                val filtered = currentTags.filter { it != tag }
                                record.copy(tags = if (filtered.isEmpty()) listOf("暂无") else filtered)
                            } else {
                                record
                            }
                        }
                        updateRecordsList(updatedRecords)
                        tempTags = tempTags - tag
                        tagToDelete = null
                    }) { Text("确认删除", color = Color.Red) }
                },
                dismissButton = { TextButton(onClick = { tagToDelete = null }) { Text("取消") } }
            )
        }

        if (tagToEdit != null) {
            AlertDialog(
                onDismissRequest = { tagToEdit = null },
                title = { Text("修改标签名称") },
                text = {
                    OutlinedTextField(
                        value = editValue,
                        onValueChange = { editValue = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        val trimmedNew = editValue.trim()
                        if (trimmedNew.isNotBlank() && trimmedNew != "暂无") {
                            val oldName = tagToEdit!!
                            tempTags = tempTags.map { if (it == oldName) trimmedNew else it }.distinct()
                            val updatedRecords = savedRecords.map { record ->
                                record.copy(tags = record.tags?.map { if (it == oldName) trimmedNew else it })
                            }
                            updateRecordsList(updatedRecords)
                            tagToEdit = null
                        }
                    }) { Text("确定") }
                },
                dismissButton = { TextButton(onClick = { tagToEdit = null }) { Text("取消") } }
            )
        }
    }

    private fun formatTime(s: Int) = "%02d:%02d".format(s / 60, s % 60)
}

// 提取为全局 Composable，以便在拆分后的文件中也能使用
@Composable
fun SummaryDialogContent(
    initialRecord: FocusRecord? = null,
    availableTags: List<String>,
    isEditMode: Boolean = false,
    onCancel: () -> Unit,
    onDiscard: () -> Unit,
    onSave: (String, String, String, String, List<String>) -> Unit
) {
    var name by remember { mutableStateOf(initialRecord?.taskName ?: "") }
    var target by remember { mutableStateOf(initialRecord?.taskTarget ?: "") }
    var result by remember { mutableStateOf(initialRecord?.actualResult ?: "") }
    var thoughts by remember { mutableStateOf(initialRecord?.thoughts ?: "") }
    var selectedTags by remember { mutableStateOf(initialRecord?.tags ?: emptyList<String>()) }
    var showDiscardConfirm by remember { mutableStateOf(false) }
    var showSaveConfirm by remember { mutableStateOf(false) }

    val requiredLabel = buildAnnotatedString {
        append("任务名称")
        withStyle(style = SpanStyle(color = Color.Red)) { append(" *") }
    }

    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(if(isEditMode) "编辑记录" else "学习总结") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 450.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(text = requiredLabel) },
                    modifier = Modifier.fillMaxWidth(),
                    isError = name.isBlank() && !isEditMode
                )

                @Suppress("DEPRECATION")
                Text("绑定标签 (多选):", style = MaterialTheme.typography.labelSmall, color = Color.Gray)
                FlowRow(modifier = Modifier.fillMaxWidth(), mainAxisSpacing = 8.dp, crossAxisSpacing = 8.dp) {
                    val tagsToShow = listOf("暂无") + availableTags
                    tagsToShow.forEach { tag ->
                        val isSelected = selectedTags.contains(tag)
                        Box(
                            modifier = Modifier
                                .border(1.dp, if(isSelected) MaterialTheme.colorScheme.primary else Color.Gray, RoundedCornerShape(16.dp))
                                .background(if(isSelected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent, RoundedCornerShape(16.dp))
                                .clickable {
                                    selectedTags = if(isSelected) selectedTags - tag else selectedTags + tag
                                }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(tag, fontSize = 12.sp, color = if(isSelected) MaterialTheme.colorScheme.primary else Color.Gray)
                        }
                    }
                }

                OutlinedTextField(value = target, onValueChange = { target = it }, label = { Text("任务目标") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = result, onValueChange = { result = it }, label = { Text("实际完成") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = thoughts, onValueChange = { thoughts = it }, label = { Text("心得体会") }, minLines = 3, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
            }
        },
        confirmButton = {
            Button(
                onClick = { showSaveConfirm = true },
                enabled = name.isNotBlank()
            ) { Text("保存") }
        },
        dismissButton = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if(!isEditMode) {
                    TextButton(onClick = { showDiscardConfirm = true }) { Text("不记录", color = Color.Red) }
                }
                TextButton(onClick = onCancel) { Text("取消") }
            }
        }
    )

    if (showSaveConfirm) {
        AlertDialog(
            onDismissRequest = { showSaveConfirm = false },
            title = { Text("确认保存") },
            text = { Text("确定保存当前的详细信息吗？") },
            confirmButton = {
                TextButton(onClick = {
                    showSaveConfirm = false
                    onSave(name, target, result, thoughts, selectedTags)
                }) { Text("确认") }
            },
            dismissButton = { TextButton(onClick = { showSaveConfirm = false }) { Text("检查一下") } }
        )
    }

    if (showDiscardConfirm) {
        AlertDialog(
            onDismissRequest = { showDiscardConfirm = false },
            title = { Text("确认放弃") },
            text = { Text("确定不保存本次专注记录吗？数据将无法找回。") },
            confirmButton = { TextButton(onClick = { showDiscardConfirm = false; onDiscard() }) { Text("确定", color = Color.Red) } },
            dismissButton = { TextButton(onClick = { showDiscardConfirm = false }) { Text("取消") } }
        )
    }
}

@Composable
fun FlowRow(
    modifier: Modifier = Modifier,
    mainAxisSpacing: androidx.compose.ui.unit.Dp = 0.dp,
    crossAxisSpacing: androidx.compose.ui.unit.Dp = 0.dp,
    content: @Composable () -> Unit
) {
    androidx.compose.ui.layout.Layout(content = content, modifier = modifier) { measurables, constraints ->
        val placeholders = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        val lines = mutableListOf<List<androidx.compose.ui.layout.Placeable>>()
        var currentLine = mutableListOf<androidx.compose.ui.layout.Placeable>()
        var currentLineWidth = 0

        placeholders.forEach { placeable ->
            if (currentLineWidth + placeable.width + mainAxisSpacing.roundToPx() > constraints.maxWidth && currentLine.isNotEmpty()) {
                lines.add(currentLine)
                currentLine = mutableListOf()
                currentLineWidth = 0
            }
            currentLine.add(placeable)
            currentLineWidth += placeable.width + mainAxisSpacing.roundToPx()
        }
        if (currentLine.isNotEmpty()) lines.add(currentLine)

        val totalHeight = lines.sumOf { it.maxOf { p -> p.height } } + (lines.size - 1).coerceAtLeast(0) * crossAxisSpacing.roundToPx()

        layout(constraints.maxWidth, totalHeight) {
            var y = 0
            lines.forEach { line ->
                var x = 0
                line.forEach { placeable ->
                    placeable.place(x, y)
                    x += placeable.width + mainAxisSpacing.roundToPx()
                }
                y += line.maxOf { it.height } + crossAxisSpacing.roundToPx()
            }
        }
    }
}