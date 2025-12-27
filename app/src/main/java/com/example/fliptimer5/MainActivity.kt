package com.example.fliptimer5

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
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
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.*
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.abs

// --- 数据模型 ---
data class FocusRecord(
    val id: Long = System.currentTimeMillis(),
    val date: String, val time: String, val taskName: String,
    val taskTarget: String, val actualResult: String, val thoughts: String,
    val focusSeconds: Int, val totalSeconds: Int, val focusRatio: Float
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
            .setContentText("计时器正在后台运行，请勿手动清理")
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setOngoing(true)
            .build()
        startForeground(1, notification)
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
    private var currentTab by mutableIntStateOf(0)
    private var showSummaryDialog by mutableStateOf(false)
    private var savedRecords by mutableStateOf(listOf<FocusRecord>())

    private var lastX = 0f; private var lastY = 0f; private var lastZ = 0f
    private val motionThreshold = 0.6f

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        prefs = getSharedPreferences("flip_timer_prefs", Context.MODE_PRIVATE)
        loadRecords()

        setContent {
            val context = LocalContext.current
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
                    bottomBar = {
                        NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.95f)) {
                            NavigationBarItem(selected = currentTab == 0, onClick = { currentTab = 0 }, icon = { Icon(Icons.Default.PlayArrow, "计时") }, label = { Text("计时") })
                            NavigationBarItem(selected = currentTab == 1, onClick = { loadRecords(); currentTab = 1 }, icon = { Icon(Icons.Default.DateRange, "数据") }, label = { Text("数据") })
                        }
                    }
                ) { innerPadding ->
                    Box(modifier = Modifier.padding(innerPadding)) {
                        if (currentTab == 0) TimerScreen(isFaceDown && isStill) else HistoryScreen(savedRecords)
                        if (showPermissionGuide) PermissionGuideDialog(onDismiss = { showPermissionGuide = false })
                        if (showSummaryDialog) {
                            SummaryDialog(
                                onCancel = { showSummaryDialog = false },
                                onDiscard = { resetAllData(); stopFocusService(); showSummaryDialog = false },
                                onSave = { n, t, r, th -> saveRecord(n, t, r, th); resetAllData(); stopFocusService(); showSummaryDialog = false }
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
            title = { Text("一加/OPPO 用户特别引导", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("检测到系统拦截了自动设置，请手动：", fontSize = 14.sp)
                    Text("1. 点击下方按钮进入“应用信息”页", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text("2. 找到“耗电管理”或“电池”", fontSize = 14.sp)
                    Text("3. 开启“允许完全后台行为”", fontSize = 14.sp, color = Color.Red)
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    // 强制跳转到应用详情页，这一步在一加手机上成功率最高
                    requestBatteryOptimizationOnePlus(context)
                    onDismiss()
                }) { Text("去设置") }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text("稍后再说") } }
        )
    }

    private fun requestBatteryOptimizationOnePlus(context: Context) {
        val packageName = context.packageName

        // 尝试跳转到具体的应用信息页（这是 ColorOS 系统的终极入口）
        try {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:$packageName")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(intent)
            Toast.makeText(context, "请点击 电池 -> 允许完全后台行为", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            // 如果详情页都进不去，跳转到总设置
            val intent = Intent(Settings.ACTION_SETTINGS).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(intent)
        }
    }

    private fun loadRecords() {
        val json = prefs.getString("records", "[]")
        val type = object : TypeToken<List<FocusRecord>>() {}.type
        savedRecords = gson.fromJson(json, type) ?: emptyList()
    }

    private fun saveRecord(name: String, target: String, result: String, note: String) {
        val sdfDate = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()); val sdfTime = SimpleDateFormat("HH:mm", Locale.getDefault())
        val now = Date()
        val newRecord = FocusRecord(
            date = sdfDate.format(now), time = sdfTime.format(now), taskName = name, taskTarget = target,
            actualResult = result, thoughts = note, focusSeconds = secondsElapsed, totalSeconds = totalTimeElapsed,
            focusRatio = if (totalTimeElapsed > 0) secondsElapsed.toFloat() / totalTimeElapsed else 0f
        )
        updateRecordsList(savedRecords.toMutableList().apply { add(0, newRecord) })
    }

    private fun updateRecordsList(newList: List<FocusRecord>) {
        prefs.edit().putString("records", gson.toJson(newList)).apply()
        savedRecords = newList
    }

    private fun resetAllData() { secondsElapsed = 0; totalTimeElapsed = 0; hasStartedLearning = false }

    override fun onResume() {
        super.onResume()
        accelerometer?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
    }

    override fun onPause() { super.onPause() }

    override fun onDestroy() {
        super.onDestroy()
        sensorManager.unregisterListener(this)
        stopFocusService()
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
        LaunchedEffect(isRunning, showSummaryDialog) { if (isRunning && !showSummaryDialog) { while (true) { delay(1000); secondsElapsed++ } } }
        LaunchedEffect(hasStartedLearning, showSummaryDialog) { if (hasStartedLearning && !showSummaryDialog) { while (hasStartedLearning) { delay(1000); totalTimeElapsed++ } } }
        Column(modifier = Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text(if (!hasStartedLearning) "请扣放手机开始" else if (isRunning) "深度专注中..." else "未专注", style = MaterialTheme.typography.titleMedium, color = if(isRunning) Color(0xFF4CAF50) else Color.Gray)
            Spacer(Modifier.height(20.dp))
            Text(formatTime(secondsElapsed), fontSize = 80.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            Text("累计计时: ${formatTime(totalTimeElapsed)}")
            Spacer(Modifier.height(60.dp))
            Button(onClick = { showSummaryDialog = true }, enabled = hasStartedLearning && !isRunning, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text("结束并保存") }
        }
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    fun HistoryScreen(records: List<FocusRecord>) {
        val calendar = Calendar.getInstance()
        var selectedYear by remember { mutableIntStateOf(calendar.get(Calendar.YEAR)) }
        var selectedMonth by remember { mutableIntStateOf(calendar.get(Calendar.MONTH) + 1) }
        var recordToShowDetail by remember { mutableStateOf<FocusRecord?>(null) }
        var showActionSheet by remember { mutableStateOf<FocusRecord?>(null) }
        var recordToEdit by remember { mutableStateOf<FocusRecord?>(null) }
        var recordToDelete by remember { mutableStateOf<FocusRecord?>(null) }

        val filteredRecords = records.filter { val parts = it.date.split("-"); parts[0].toInt() == selectedYear && parts[1].toInt() == selectedMonth }
        val grouped = filteredRecords.groupBy { it.date }

        Column(modifier = Modifier.fillMaxSize()) {
            Surface(color = MaterialTheme.colorScheme.surfaceVariant, shadowElevation = 4.dp) {
                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    IconButton(onClick = { if (selectedMonth == 1) { selectedMonth = 12; selectedYear-- } else { selectedMonth-- } }) { Icon(Icons.Default.KeyboardArrowLeft, null) }
                    Text("${selectedYear}年 ${selectedMonth}月", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    IconButton(onClick = { if (selectedMonth == 12) { selectedMonth = 1; selectedYear++ } else { selectedMonth++ } }) { Icon(Icons.Default.KeyboardArrowRight, null) }
                }
            }
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                item {
                    val tl = filteredRecords.sumOf { it.totalSeconds }; val tf = filteredRecords.sumOf { it.focusSeconds }
                    Card(modifier = Modifier.fillMaxWidth().padding(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f))) {
                        Row(modifier = Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.SpaceAround) {
                            StatItem("总学习", formatTime(tl)); StatItem("总专注", formatTime(tf)); StatItem("占比", if(tl>0) "${(tf*100/tl)}%" else "0%")
                        }
                    }
                }
                items(grouped.keys.sortedDescending().toList()) { date ->
                    var exp by remember { mutableStateOf(false) }
                    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).clickable { exp = !exp }) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(date, fontWeight = FontWeight.Bold)
                            AnimatedVisibility(visible = exp) {
                                Column {
                                    grouped[date]?.forEach { record ->
                                        Surface(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).combinedClickable(onClick = { recordToShowDetail = record }, onLongClick = { showActionSheet = record }), color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(8.dp)) {
                                            Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) { Text(record.taskName); Text(formatTime(record.focusSeconds), color = Color(0xFF4CAF50)) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (recordToShowDetail != null) DetailDialog(recordToShowDetail!!, { recordToShowDetail = null })
        if (showActionSheet != null) {
            AlertDialog(onDismissRequest = { showActionSheet = null }, title = { Text("操作") },
                confirmButton = { TextButton(onClick = { recordToEdit = showActionSheet; showActionSheet = null }) { Text("编辑") } },
                dismissButton = { TextButton(onClick = { recordToDelete = showActionSheet; showActionSheet = null }) { Text("删除", color = Color.Red) } })
        }
        if (recordToEdit != null) {
            SummaryDialog(initialRecord = recordToEdit, isEditMode = true, onCancel = { recordToEdit = null }, onDiscard = {},
                onSave = { n, t, r, th -> updateRecordsList(savedRecords.map { if(it.id == recordToEdit!!.id) it.copy(taskName = n, taskTarget = t, actualResult = r, thoughts = th) else it }); recordToEdit = null })
        }
        if (recordToDelete != null) {
            AlertDialog(onDismissRequest = { recordToDelete = null }, title = { Text("确认删除") }, confirmButton = { TextButton(onClick = { updateRecordsList(savedRecords.filter { it.id != recordToDelete!!.id }); recordToDelete = null }) { Text("确认") } })
        }
    }

    @Composable fun DetailDialog(record: FocusRecord, onDismiss: () -> Unit) { AlertDialog(onDismissRequest = onDismiss, title = { Text("详情") }, text = { Column { DetailItem("任务", record.taskName); DetailItem("体会", record.thoughts) } }, confirmButton = { Button(onClick = onDismiss) { Text("关闭") } }) }
    @Composable fun DetailItem(l: String, v: String) { Column(Modifier.padding(vertical = 4.dp)) { Text(l, style = MaterialTheme.typography.labelSmall, color = Color.Gray); Text(v.ifBlank { "无" }) } }
    @Composable fun StatItem(t: String, v: String) { Column(horizontalAlignment = Alignment.CenterHorizontally) { Text(t, style = MaterialTheme.typography.labelSmall); Text(v, fontWeight = FontWeight.Bold) } }

    @Composable
    fun SummaryDialog(initialRecord: FocusRecord? = null, isEditMode: Boolean = false, onCancel: () -> Unit, onDiscard: () -> Unit, onSave: (String, String, String, String) -> Unit) {
        var name by remember { mutableStateOf(initialRecord?.taskName ?: "") }; var target by remember { mutableStateOf(initialRecord?.taskTarget ?: "") }
        var result by remember { mutableStateOf(initialRecord?.actualResult ?: "") }; var thoughts by remember { mutableStateOf(initialRecord?.thoughts ?: "") }
        AlertDialog(onDismissRequest = onCancel, title = { Text("学习总结") },
            text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("任务名称") })
                OutlinedTextField(value = target, onValueChange = { target = it }, label = { Text("任务目标") })
                OutlinedTextField(value = result, onValueChange = { result = it }, label = { Text("实际完成") })
                OutlinedTextField(value = thoughts, onValueChange = { thoughts = it }, label = { Text("心得体会") }, minLines = 3)
            }},
            confirmButton = { Button(onClick = { onSave(name, target, result, thoughts) }, enabled = name.isNotBlank()) { Text("保存") } },
            dismissButton = { if(!isEditMode) TextButton(onClick = onDiscard) { Text("放弃保存", color = Color.Red) } else TextButton(onClick = onCancel) { Text("取消") } })
    }

    private fun formatTime(s: Int) = "%02d:%02d".format(s / 60, s % 60)
}