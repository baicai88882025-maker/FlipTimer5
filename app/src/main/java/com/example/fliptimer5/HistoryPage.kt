package com.example.fliptimer5

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import java.io.FileOutputStream
import java.util.*
import kotlin.math.ceil

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(
    records: List<FocusRecord>,
    topPadding: Dp,
    availableTags: List<String>,
    onUpdateRecords: (List<FocusRecord>) -> Unit
) {
    val context = LocalContext.current
    val calendar = Calendar.getInstance()
    var selectedYear by remember { mutableIntStateOf(calendar.get(Calendar.YEAR)) }
    var selectedMonth by remember { mutableIntStateOf(calendar.get(Calendar.MONTH) + 1) }
    var recordToShowDetail by remember { mutableStateOf<FocusRecord?>(null) }
    var showActionSheet by remember { mutableStateOf<FocusRecord?>(null) }
    var recordToEdit by remember { mutableStateOf<FocusRecord?>(null) }
    var recordToDelete by remember { mutableStateOf<FocusRecord?>(null) }

    // 控制导出弹窗和文件名输入
    var showExportConfirm by remember { mutableStateOf(false) }
    var customFileName by remember { mutableStateOf("") }

    var viewMode by remember { mutableIntStateOf(0) }
    var chartMetric by remember { mutableIntStateOf(1) } // 0: 专注度, 1: 总学习时间, 2: 专注时间
    var showMetricMenu by remember { mutableStateOf(false) }

    val filteredRecords = records.filter {
        val parts = it.date.split("-")
        parts.size >= 3 && parts[0].toInt() == selectedYear && parts[1].toInt() == selectedMonth
    }

    // --- 核心修复点：将月度总计变量提升到此处，确保弹窗可见 ---
    val totalMonthSeconds = filteredRecords.sumOf { it.totalSeconds }
    val focusMonthSeconds = filteredRecords.sumOf { it.focusSeconds }

    // 预处理标签数据供图表和导出使用
    val allMonthTags = filteredRecords.flatMap { it.tags ?: listOf("暂无") }.distinct()
    val tagDataList = allMonthTags.map { tagName ->
        val tasksWithTag = filteredRecords.filter { it.tags?.contains(tagName) == true || (tagName == "暂无" && it.tags.isNullOrEmpty()) }
        val avgRatio = if(tasksWithTag.isNotEmpty()) (tasksWithTag.map { it.focusRatio }.sum() / tasksWithTag.size) * 100f else 0f
        val totalMin = tasksWithTag.sumOf { it.totalSeconds } / 60f
        val focusMin = tasksWithTag.sumOf { it.focusSeconds } / 60f
        val metricValue = when(chartMetric) { 0 -> avgRatio; 1 -> totalMin; else -> focusMin }
        Quadruple(tagName, metricValue, avgRatio, tasksWithTag)
    }.sortedByDescending { it.second }

    Column(modifier = Modifier.fillMaxSize()) {
        Surface(color = MaterialTheme.colorScheme.surfaceVariant, shadowElevation = 4.dp) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = topPadding)
                    .padding(bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                IconButton(onClick = { if (selectedMonth == 1) { selectedMonth = 12; selectedYear-- } else { selectedMonth-- } }) { Icon(Icons.Default.KeyboardArrowLeft, null) }
                Text("${selectedYear}年 ${selectedMonth}月", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                IconButton(onClick = { if (selectedMonth == 12) { selectedMonth = 1; selectedYear++ } else { selectedMonth++ } }) { Icon(Icons.Default.KeyboardArrowRight, null) }
            }
        }

        Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 1.dp) {
            Column {
                Card(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f))
                ) {
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Row(modifier = Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.SpaceAround) {
                            StatItem("总学习", formatTime(totalMonthSeconds))
                            StatItem("总专注", formatTime(focusMonthSeconds))
                            StatItem("专注度", if(totalMonthSeconds > 0) "%.1f%%".format(focusMonthSeconds.toFloat() * 100 / totalMonthSeconds) else "0.0%")
                        }
                        // 导出按钮
                        IconButton(
                            onClick = {
                                if (filteredRecords.isNotEmpty()) {
                                    customFileName = "反转计时-${selectedYear}年${selectedMonth}月数据"
                                    showExportConfirm = true
                                } else {
                                    Toast.makeText(context, "当前月份无数据，无法导出", Toast.LENGTH_SHORT).show()
                                }
                            },
                            modifier = Modifier.align(Alignment.TopEnd).padding(4.dp)
                        ) {
                            Icon(Icons.Default.Share, contentDescription = "导出PDF", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 16.dp)) {
                        Text("展示: ", style = MaterialTheme.typography.labelSmall, color = Color.Gray)
                        SingleChoiceSegmentedButtonRow(modifier = Modifier.height(32.dp)) {
                            SegmentedButton(
                                selected = viewMode == 0,
                                onClick = { viewMode = 0 },
                                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2)
                            ) { Text("日期", fontSize = 11.sp) }
                            SegmentedButton(
                                selected = viewMode == 1,
                                onClick = { viewMode = 1 },
                                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2)
                            ) { Text("标签", fontSize = 11.sp) }
                        }
                    }

                    Box(modifier = Modifier.padding(end = 16.dp)) {
                        OutlinedButton(
                            onClick = { showMetricMenu = true },
                            modifier = Modifier.height(32.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                when(chartMetric) { 0 -> "专注度"; 2 -> "专注时间"; else -> "总学习时间" },
                                fontSize = 11.sp
                            )
                            Icon(Icons.Default.ArrowDropDown, null, modifier = Modifier.size(16.dp))
                        }
                        DropdownMenu(expanded = showMetricMenu, onDismissRequest = { showMetricMenu = false }) {
                            DropdownMenuItem(text = { Text("专注度") }, onClick = { chartMetric = 0; showMetricMenu = false })
                            DropdownMenuItem(text = { Text("总学习时间") }, onClick = { chartMetric = 1; showMetricMenu = false })
                            DropdownMenuItem(text = { Text("专注时间") }, onClick = { chartMetric = 2; showMetricMenu = false })
                        }
                    }
                }
            }
        }

        LazyColumn(modifier = Modifier.fillMaxSize()) {
            if (filteredRecords.isEmpty()) {
                item {
                    Box(modifier = Modifier.fillParentMaxSize().padding(bottom = 100.dp), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Default.DateRange, null, modifier = Modifier.size(64.dp), tint = Color.LightGray)
                            Spacer(Modifier.height(16.dp))
                            Text("当前月份无记录", style = MaterialTheme.typography.bodyLarge, color = Color.Gray)
                        }
                    }
                }
            } else {
                if (viewMode == 0) {
                    item { FocusLineChart(selectedYear, selectedMonth, filteredRecords, chartMetric) }
                    val groupedByDate = filteredRecords.groupBy { it.date }
                    items(groupedByDate.keys.sortedDescending().toList()) { date ->
                        var exp by remember { mutableStateOf(false) }
                        val dayTasks = groupedByDate[date] ?: emptyList()
                        val dayAvgRatio = if(dayTasks.isNotEmpty()) { dayTasks.map { it.focusRatio }.sum() / dayTasks.size } else 0f
                        ExpandableGroupCard(
                            title = date,
                            subtitle = "专注度: %.1f%% (%d项)".format(dayAvgRatio * 100f, dayTasks.size),
                            isExpanded = exp,
                            onToggle = { exp = !exp },
                            records = dayTasks,
                            onRecordClick = { recordToShowDetail = it },
                            onRecordLongClick = { showActionSheet = it }
                        )
                    }
                } else {
                    item { TagLineChart(tagDataList, chartMetric) }
                    items(tagDataList) { (tagName, _, avgRatio, tasks) ->
                        var exp by remember { mutableStateOf(false) }
                        ExpandableGroupCard(
                            title = tagName,
                            subtitle = "专注度: %.1f%% (%d项)".format(avgRatio, tasks.size),
                            isExpanded = exp,
                            onToggle = { exp = !exp },
                            records = tasks,
                            onRecordClick = { recordToShowDetail = it },
                            onRecordLongClick = { showActionSheet = it },
                            titleColor = Color(0xFF2E7D32)
                        )
                    }
                }
            }
        }
    }

    // --- 弹窗逻辑区块 ---

    if (showExportConfirm) {
        AlertDialog(
            onDismissRequest = { showExportConfirm = false },
            title = { Text("自定义文档名称") },
            text = {
                Column {
                    Text("导出模式：${if(viewMode==0) "按日期" else "按标签"}", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                    Text("数据将导出为PDF文件，请确认文件名：", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = customFileName,
                        onValueChange = { customFileName = it },
                        label = { Text("文件名") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        trailingIcon = { Text(".pdf", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(end = 8.dp)) }
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val finalName = customFileName.ifBlank { "反转计时-${selectedYear}年${selectedMonth}月数据" }
                        showExportConfirm = false
                        exportDetailedPdf(context, filteredRecords, tagDataList, finalName, viewMode, totalMonthSeconds, focusMonthSeconds)
                    },
                    enabled = customFileName.isNotBlank()
                ) {
                    Text("导出")
                }
            },
            dismissButton = {
                TextButton(onClick = { showExportConfirm = false }) {
                    Text("取消")
                }
            }
        )
    }

    if (recordToShowDetail != null) DetailDialog(recordToShowDetail!!, { recordToShowDetail = null })
    if (showActionSheet != null) {
        AlertDialog(onDismissRequest = { showActionSheet = null }, title = { Text("操作") },
            confirmButton = { TextButton(onClick = { recordToEdit = showActionSheet; showActionSheet = null }) { Text("编辑") } },
            dismissButton = { TextButton(onClick = { recordToDelete = showActionSheet; showActionSheet = null }) { Text("删除", color = Color.Red) } })
    }
    if (recordToEdit != null) {
        SummaryDialogContent(initialRecord = recordToEdit, availableTags = availableTags, isEditMode = true, onCancel = { recordToEdit = null }, onDiscard = {},
            onSave = { n, t, r, th, tags ->
                onUpdateRecords(records.map { if(it.id == recordToEdit!!.id) it.copy(taskName = n, taskTarget = t, actualResult = r, thoughts = th, tags = if(tags.isEmpty()) listOf("暂无") else tags) else it })
                recordToEdit = null
            })
    }
    if (recordToDelete != null) {
        AlertDialog(onDismissRequest = { recordToDelete = null }, title = { Text("确认删除记录") }, confirmButton = { TextButton(onClick = { onUpdateRecords(records.filter { it.id != recordToDelete!!.id }); recordToDelete = null }) { Text("确认", color = Color.Red) } }, dismissButton = { TextButton(onClick = { recordToDelete = null }) { Text("取消") } })
    }
}

private fun exportDetailedPdf(
    context: Context,
    records: List<FocusRecord>,
    tagData: List<Quadruple<String, Float, Float, List<FocusRecord>>>,
    fileName: String,
    viewMode: Int,
    totalSec: Int,
    focusSec: Int
) {
    val pdfDocument = PdfDocument()
    val paint = Paint()
    val boldPaint = Paint().apply { typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }

    var currentPageNumber = 1
    var pageInfo = PdfDocument.PageInfo.Builder(595, 842, currentPageNumber).create()
    var page = pdfDocument.startPage(pageInfo)
    var canvas = page.canvas
    var yPos = 40f

    fun checkNewPage(neededHeight: Float) {
        if (yPos + neededHeight > 800f) {
            pdfDocument.finishPage(page)
            currentPageNumber++
            pageInfo = PdfDocument.PageInfo.Builder(595, 842, currentPageNumber).create()
            page = pdfDocument.startPage(pageInfo)
            canvas = page.canvas
            yPos = 40f
        }
    }

    try {
        try {
            val icon = BitmapFactory.decodeResource(context.resources, R.mipmap.tubiao)
            val scaledIcon = Bitmap.createScaledBitmap(icon, 30, 30, true)
            canvas.drawBitmap(scaledIcon, 40f, 30f, paint)
        } catch (e: Exception) {}

        boldPaint.textSize = 18f
        canvas.drawText("反转计时", 80f, 52f, boldPaint)

        paint.textSize = 10f
        paint.color = android.graphics.Color.GRAY
        canvas.drawText("报表类型: ${if(viewMode==0) "日期视图" else "标签视图"}", 450f, 40f, paint)
        canvas.drawText("打印时间: ${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date())}", 400f, 55f, paint)

        yPos = 100f
        paint.color = android.graphics.Color.BLACK
        paint.strokeWidth = 2f
        canvas.drawLine(40f, yPos, 555f, yPos, paint)

        yPos += 30f
        boldPaint.textSize = 14f
        canvas.drawText("月度数据概览", 40f, yPos, boldPaint)

        yPos += 25f
        paint.textSize = 11f
        canvas.drawText("累计学习时间: ${formatTime(totalSec)}", 40f, yPos, paint)
        canvas.drawText("累计专注时间: ${formatTime(focusSec)}", 200f, yPos, paint)
        canvas.drawText("平均专注度: ${if(totalSec>0) "%.1f%%".format(focusSec.toFloat()*100/totalSec) else "0%"}", 360f, yPos, paint)

        yPos += 20f
        canvas.drawLine(40f, yPos, 555f, yPos, Paint().apply { color = android.graphics.Color.LTGRAY })

        yPos += 40f
        if (viewMode == 0) {
            val groupedByDate = records.groupBy { it.date }.toSortedMap(compareByDescending { it })
            groupedByDate.forEach { (date, tasks) ->
                checkNewPage(100f)
                boldPaint.textSize = 12f
                boldPaint.color = android.graphics.Color.rgb(46, 125, 50)
                canvas.drawText("■ 日期: $date", 40f, yPos, boldPaint)
                yPos += 25f

                tasks.forEach { task ->
                    checkNewPage(120f)
                    drawTaskInPdf(canvas, task, yPos, paint, boldPaint)
                    yPos += 110f
                }
                yPos += 15f
            }
        } else {
            tagData.forEach { data ->
                val tagName = data.first
                val tasks = data.fourth
                checkNewPage(100f)
                boldPaint.textSize = 12f
                boldPaint.color = android.graphics.Color.rgb(21, 101, 192)
                canvas.drawText("● 标签: $tagName", 40f, yPos, boldPaint)
                yPos += 25f

                tasks.forEach { task ->
                    checkNewPage(120f)
                    drawTaskInPdf(canvas, task, yPos, paint, boldPaint)
                    yPos += 110f
                }
                yPos += 15f
            }
        }

        pdfDocument.finishPage(page)

        val resolver = context.contentResolver
        val contentValues = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "$fileName.pdf")
            put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
        }

        // --- 核心修复点：针对 API 26 兼容性处理 ---
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Downloads.EXTERNAL_CONTENT_URI
        } else {
            MediaStore.Files.getContentUri("external")
        }

        val uri = resolver.insert(collection, contentValues)
        if (uri != null) {
            resolver.openOutputStream(uri)?.use { outputStream ->
                pdfDocument.writeTo(outputStream)
                Toast.makeText(context, "导出成功！已保存到下载目录", Toast.LENGTH_LONG).show()
            }
        }
    } catch (e: Exception) {
        Toast.makeText(context, "导出失败: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
    } finally {
        pdfDocument.close()
    }
}

private fun drawTaskInPdf(canvas: android.graphics.Canvas, task: FocusRecord, startY: Float, p: Paint, bp: Paint) {
    val left = 60f
    p.textSize = 10f
    p.color = android.graphics.Color.BLACK
    bp.textSize = 10f
    bp.color = android.graphics.Color.BLACK

    canvas.drawText("任务名称: ${task.taskName}", left, startY, bp)
    canvas.drawText("专注度: %.1f%%".format(task.focusRatio * 100), 450f, startY, bp)

    canvas.drawText("开始时间: ${task.time}", left, startY + 18f, p)
    canvas.drawText("专注/总时长: ${formatTime(task.focusSeconds)} / ${formatTime(task.totalSeconds)}", 200f, startY + 18f, p)

    canvas.drawText("目标任务: ${task.taskTarget.ifBlank { "未填写" }}", left, startY + 36f, p)
    canvas.drawText("实际执行: ${task.actualResult.ifBlank { "未填写" }}", left, startY + 54f, p)
    canvas.drawText("心得体会: ${task.thoughts.ifBlank { "无" }}", left, startY + 72f, p)

    val tags = task.tags?.joinToString(", ") ?: "无"
    canvas.drawText("关联标签: $tags", left, startY + 90f, p)

    val lineP = Paint().apply { color = android.graphics.Color.rgb(240, 240, 240); strokeWidth = 1f }
    canvas.drawLine(left, startY + 100f, 550f, startY + 100f, lineP)
}

private fun formatTime(s: Int) = "%02d:%02d".format(s / 60, s % 60)

data class Quadruple<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

@Composable
fun TagLineChart(tagData: List<Quadruple<String, Float, Float, List<FocusRecord>>>, metric: Int) {
    if (tagData.isEmpty()) return
    val maxVal = tagData.maxOfOrNull { it.second } ?: 0f
    val chartMax = if (metric == 0) 100f else (ceil(maxVal / 60f) * 60f).coerceAtLeast(60f)
    val itemWidth = 80.dp
    val chartHeight = 180.dp
    val yAxisWidth = 45.dp
    val scrollState = rememberScrollState()
    val chartTitle = when(metric) { 0 -> "标签专注度对比 (%)"; 2 -> "标签专注时长 (分钟)"; else -> "标签学习时长 (分钟)" }

    Column(modifier = Modifier.padding(vertical = 16.dp)) {
        Text(chartTitle, style = MaterialTheme.typography.labelMedium, color = Color.Gray, modifier = Modifier.padding(start = 25.dp))
        Row(modifier = Modifier.fillMaxWidth().height(chartHeight + 50.dp)) {
            Column(modifier = Modifier.width(yAxisWidth).height(chartHeight), verticalArrangement = Arrangement.SpaceBetween, horizontalAlignment = Alignment.End) {
                val labels = listOf(chartMax.toInt(), (chartMax*0.75).toInt(), (chartMax*0.5).toInt(), (chartMax*0.25).toInt(), 0)
                labels.forEach { label -> Text(label.toString(), fontSize = 10.sp, color = Color.Gray, modifier = Modifier.padding(end = 6.dp)) }
            }
            Column(modifier = Modifier.weight(1f).horizontalScroll(scrollState)) {
                Box(modifier = Modifier.width(itemWidth * tagData.size)) {
                    Canvas(modifier = Modifier.fillMaxWidth().height(chartHeight).padding(horizontal = itemWidth / 2)) {
                        val canvasWidth = size.width
                        val canvasHeight = size.height
                        val spacing = if(tagData.size > 1) canvasWidth / (tagData.size - 1) else canvasWidth
                        for (i in 0..4) {
                            val y = canvasHeight * (i / 4f)
                            drawLine(Color.LightGray.copy(alpha = 0.2f), Offset(0f, y), Offset(canvasWidth, y), strokeWidth = 1f)
                        }
                        val path = Path()
                        tagData.forEachIndexed { index, data ->
                            val value = data.second
                            val x = index * spacing
                            val y = canvasHeight - (if(chartMax > 0f) value / chartMax * canvasHeight else 0f)
                            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
                            drawCircle(color = Color(0xFF2E7D32), radius = 6f, center = Offset(x, y))
                            if (value > 0) {
                                drawContext.canvas.nativeCanvas.apply {
                                    val paint = android.graphics.Paint().apply { color = android.graphics.Color.GRAY; textSize = 22f; textAlign = android.graphics.Paint.Align.CENTER }
                                    val text = if(metric == 0) "%.0f%%".format(value) else value.toInt().toString()
                                    drawText(text, x, y - 20f, paint)
                                }
                            }
                        }
                        drawPath(path, color = Color(0xFF4CAF50).copy(alpha = 0.7f), style = Stroke(width = 2.dp.toPx()))
                    }
                }
                Row(modifier = Modifier.width(itemWidth * tagData.size)) {
                    tagData.forEach { data ->
                        Box(modifier = Modifier.width(itemWidth), contentAlignment = Alignment.Center) {
                            Text(text = data.first, fontSize = 9.sp, color = Color.Gray, maxLines = 1, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun FocusLineChart(year: Int, month: Int, records: List<FocusRecord>, metric: Int) {
    val calendar = Calendar.getInstance()
    calendar.set(year, month - 1, 1)
    val daysInMonth = calendar.getActualMaximum(Calendar.DAY_OF_MONTH)
    val now = Calendar.getInstance()
    val isCurrentMonth = (now.get(Calendar.MONTH) + 1 == month && now.get(Calendar.YEAR) == year)
    val currentDay = if (isCurrentMonth) now.get(Calendar.DAY_OF_MONTH) else 0
    val dayData = FloatArray(daysInMonth) { 0f }
    val dayWeight = IntArray(daysInMonth) { 0 }

    records.forEach { record ->
        val parts = record.date.split("-")
        if (parts.size >= 3) {
            val d = parts[2].toIntOrNull() ?: 0
            if (d in 1..daysInMonth) {
                when(metric) {
                    0 -> { dayData[d-1] += record.focusRatio; dayWeight[d-1]++ }
                    1 -> dayData[d-1] += record.totalSeconds / 60f
                    2 -> dayData[d-1] += record.focusSeconds / 60f
                }
            }
        }
    }
    if (metric == 0) {
        dayData.indices.forEach { i -> if(dayWeight[i] > 0) dayData[i] = (dayData[i] / dayWeight[i].toFloat()) * 100f }
    }
    val maxRawValue = dayData.maxOrNull() ?: 0f
    val chartMax = if (metric == 0) 100f else (ceil(maxRawValue / 60f) * 60f).coerceAtLeast(60f)
    val scrollState = rememberScrollState()
    val dayWidth = 50.dp
    val chartHeight = 180.dp
    val yAxisWidth = 45.dp
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val screenWidth = configuration.screenWidthDp.dp

    LaunchedEffect(currentDay, year, month, metric) {
        if (currentDay > 0) {
            with(density) {
                val totalWidthPx = (dayWidth * daysInMonth).toPx()
                val visibleWidthPx = (screenWidth - yAxisWidth).toPx()
                val targetItemPx = (currentDay - 1) * dayWidth.toPx()
                val thresholdPx = totalWidthPx - visibleWidthPx
                if (targetItemPx >= thresholdPx - dayWidth.toPx() * 1.5f) {
                    scrollState.scrollTo(thresholdPx.toInt().coerceAtLeast(0))
                } else {
                    val scrollTo = (targetItemPx - visibleWidthPx / 2f).coerceAtLeast(0f)
                    scrollState.scrollTo(scrollTo.toInt())
                }
            }
        }
    }

    val chartTitle = when(metric) { 0 -> "专注度趋势 (%)"; 2 -> "专注时长趋势 (分钟)"; else -> "总学习时长趋势 (分钟)" }

    Column(modifier = Modifier.padding(vertical = 16.dp)) {
        Text(chartTitle, style = MaterialTheme.typography.labelMedium, color = Color.Gray, modifier = Modifier.padding(start = 25.dp))
        Row(modifier = Modifier.fillMaxWidth().height(chartHeight + 40.dp)) {
            Column(modifier = Modifier.width(yAxisWidth).height(chartHeight), verticalArrangement = Arrangement.SpaceBetween, horizontalAlignment = Alignment.End) {
                val labels = listOf(chartMax.toInt(), (chartMax*0.75).toInt(), (chartMax*0.5).toInt(), (chartMax*0.25).toInt(), 0)
                labels.forEach { label -> Text(label.toString(), fontSize = 10.sp, color = Color.Gray, modifier = Modifier.padding(end = 6.dp)) }
            }
            Column(modifier = Modifier.weight(1f).horizontalScroll(scrollState)) {
                Box(modifier = Modifier.width(dayWidth * daysInMonth)) {
                    Canvas(modifier = Modifier.fillMaxWidth().height(chartHeight).padding(start = dayWidth / 2, end = dayWidth / 2)) {
                        val width = size.width
                        val height = size.height
                        val spacePerDay = if(daysInMonth > 1) width / (daysInMonth - 1) else width
                        for (i in 0..4) {
                            val y = height * (i / 4f)
                            drawLine(Color.LightGray.copy(alpha = 0.2f), Offset(0f, y), Offset(width, y), strokeWidth = 1f)
                        }
                        val path = Path()
                        dayData.forEachIndexed { index, value ->
                            val x = index * spacePerDay
                            val y = height - (if(chartMax > 0f) value / chartMax * height else 0f)
                            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
                            drawCircle(color = if (index + 1 == currentDay) Color(0xFF4CAF50) else Color(0xFF2E7D32), radius = if (index + 1 == currentDay) 12f else 6f, center = Offset(x, y))
                            if (value > 0) {
                                drawContext.canvas.nativeCanvas.apply {
                                    val paint = android.graphics.Paint().apply { color = android.graphics.Color.GRAY; textSize = 24f; textAlign = android.graphics.Paint.Align.CENTER; isFakeBoldText = index + 1 == currentDay }
                                    val text = if(metric == 0) "%.0f%%".format(value) else value.toInt().toString()
                                    drawText(text, x, y - 20f, paint)
                                }
                            }
                        }
                        drawPath(path, color = Color(0xFF4CAF50).copy(alpha = 0.7f), style = Stroke(width = 2.dp.toPx()))
                    }
                }
                Row(modifier = Modifier.width(dayWidth * daysInMonth)) {
                    for (i in 1..daysInMonth) {
                        Box(modifier = Modifier.width(dayWidth), contentAlignment = Alignment.Center) {
                            Text(text = i.toString(), fontSize = 10.sp, color = if (i == currentDay) Color(0xFF4CAF50) else Color.Gray, fontWeight = if (i == currentDay) FontWeight.Bold else FontWeight.Normal)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ExpandableGroupCard(
    title: String,
    subtitle: String,
    isExpanded: Boolean,
    onToggle: () -> Unit,
    records: List<FocusRecord>,
    onRecordClick: (FocusRecord) -> Unit,
    onRecordLongClick: (FocusRecord) -> Unit,
    titleColor: Color = MaterialTheme.colorScheme.onSurface
) {
    val groupFocusSec = records.sumOf { it.focusSeconds }
    val groupTotalSec = records.sumOf { it.totalSeconds }
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).clickable { onToggle() }) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, fontWeight = FontWeight.Bold, color = titleColor, fontSize = 16.sp)
                    Spacer(Modifier.height(4.dp))
                    Text("专注时间: ${formatTime(groupFocusSec)}", style = MaterialTheme.typography.labelSmall, color = Color.Gray)
                    Text("学习时间: ${formatTime(groupTotalSec)}", style = MaterialTheme.typography.labelSmall, color = Color.Gray)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    Icon(if (isExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, null, tint = Color.Gray, modifier = Modifier.size(20.dp))
                }
            }
            AnimatedVisibility(visible = isExpanded) {
                Column(Modifier.padding(top = 12.dp)) {
                    records.forEach { record ->
                        Surface(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp).combinedClickable(onClick = { onRecordClick(record) }, onLongClick = { onRecordLongClick(record) }),
                            color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(12.dp), shadowElevation = 1.dp
                        ) {
                            Column(Modifier.padding(12.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(record.taskName, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                    Text("%.1f%%".format(record.focusRatio * 100f), color = Color(0xFF4CAF50), fontWeight = FontWeight.Bold)
                                }
                                TagRow(tags = if (record.tags.isNullOrEmpty()) listOf("暂无") else record.tags!!)
                                Spacer(Modifier.height(10.dp))
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.Refresh, null, tint = Color.Gray, modifier = Modifier.size(12.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("专注: ${formatTime(record.focusSeconds)}", style = MaterialTheme.typography.labelSmall, color = Color.Gray)
                                    Spacer(Modifier.width(16.dp))
                                    Icon(Icons.Default.DateRange, null, tint = Color.Gray, modifier = Modifier.size(12.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("学习: ${formatTime(record.totalSeconds)}", style = MaterialTheme.typography.labelSmall, color = Color.Gray)
                                }
                                Spacer(Modifier.height(4.dp))
                                Text("时间: ${record.date} ${record.time}", style = MaterialTheme.typography.labelSmall, color = Color.LightGray)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun TagRow(tags: List<String>) {
    Row(modifier = Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        tags.forEach { tag ->
            Box(modifier = Modifier.background(Color(0x1A4CAF50), RoundedCornerShape(16.dp)).border(1.dp, Color(0xFF4CAF50).copy(alpha = 0.5f), RoundedCornerShape(16.dp)).padding(horizontal = 10.dp, vertical = 2.dp)) {
                Text(tag, fontSize = 10.sp, color = Color(0xFF2E7D32), fontWeight = FontWeight.Medium)
            }
        }
    }
}

@Composable
fun DetailDialog(record: FocusRecord, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("任务详情", fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column {
                        Text(record.time, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Column(Modifier.padding(top = 2.dp)) {
                            Text("学习日期: ${record.date}", style = MaterialTheme.typography.labelSmall, color = Color.Gray)
                            Text("学习时间: ${formatTime(record.totalSeconds)}", style = MaterialTheme.typography.labelSmall, color = Color.Gray)
                            Text("专注时间: ${formatTime(record.focusSeconds)}", style = MaterialTheme.typography.labelSmall, color = Color.Gray)
                        }
                    }
                    Text("%.1f%%".format(record.focusRatio * 100f), color = Color(0xFF4CAF50), fontWeight = FontWeight.Bold, fontSize = 24.sp)
                }
                Spacer(Modifier.height(8.dp))
                TagRow(tags = if (record.tags.isNullOrEmpty()) listOf("暂无") else record.tags!!)
                HorizontalDivider(Modifier.padding(vertical = 12.dp))
                DetailItem("任务名", record.taskName)
                DetailItem("任务目标", record.taskTarget)
                DetailItem("实际完成", record.actualResult)
                DetailItem("心得体会", record.thoughts)
            }
        },
        confirmButton = { Button(onClick = onDismiss) { Text("关闭") } }
    )
}

@Composable fun DetailItem(l: String, v: String) {
    Column(Modifier.padding(vertical = 4.dp)) {
        Text(l, style = MaterialTheme.typography.labelSmall, color = Color.Gray)
        Text(v.ifBlank { "无" }, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable fun StatItem(t: String, v: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(t, style = MaterialTheme.typography.labelSmall); Text(v, fontWeight = FontWeight.Bold)
    }
}