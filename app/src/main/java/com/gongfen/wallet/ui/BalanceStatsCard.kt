package com.gongfen.wallet.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gongfen.wallet.data.Amounts
import com.gongfen.wallet.data.LedgerOpEntity
import com.gongfen.wallet.ui.theme.AppColors
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.abs

data class BalancePoint(val day: LocalDate, val balanceMilli: Long)

fun dailyBalances(ops: List<LedgerOpEntity>, userId: String, start: LocalDate, end: LocalDate): List<BalancePoint> {
    if (end.isBefore(start)) return emptyList()
    val zone = ZoneId.systemDefault()
    val startAt = start.atStartOfDay(zone).toInstant().toEpochMilli()
    val sorted = ops.sortedBy { it.occurredAt }
    var running = sorted.filter { it.occurredAt < startAt }
        .sumOf { op -> op.participants().firstOrNull { it.userId == userId }?.deltaMilli ?: 0L }
    val byDay = sorted.groupBy { Instant.ofEpochMilli(it.occurredAt).atZone(zone).toLocalDate() }
    val result = mutableListOf<BalancePoint>()
    var day = start
    while (!day.isAfter(end)) {
        byDay[day]?.forEach { op ->
            running += op.participants().firstOrNull { it.userId == userId }?.deltaMilli ?: 0L
        }
        result += BalancePoint(day, running)
        day = day.plusDays(1)
    }
    return result
}

@Composable
fun BalanceStatsCard(
    ops: List<LedgerOpEntity>,
    userId: String,
    currency: String,
    onClick: () -> Unit
) {
    val points = remember(ops, userId) {
        val end = LocalDate.now()
        dailyBalances(ops, userId, end.minusDays(6), end)
    }
    CardBox(modifier = Modifier.clickable(onClick = onClick)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("余额统计", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text("近 7 天  ›", color = AppColors.muted, style = MaterialTheme.typography.labelSmall)
        }
        BalanceChart(points, currency, showAllDates = true)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            Text("点击查看近一个月收盘余额", color = AppColors.muted,
                style = MaterialTheme.typography.labelSmall)
            Icon(Icons.Outlined.ChevronRight, null, tint = AppColors.muted, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
fun BalanceChart(points: List<BalancePoint>, currency: String, showAllDates: Boolean) {
    val green = AppColors.green
    val gold = AppColors.gold
    val border = AppColors.border
    val muted = AppColors.muted
    val maxAbs = maxOf(1L, points.maxOfOrNull { abs(it.balanceMilli) } ?: 1L)

    val chartHeight = if (showAllDates) 132.dp else 124.dp
    val dateColor = androidx.compose.ui.graphics.lerp(muted, AppColors.card, 0.18f)
    Row(Modifier.fillMaxWidth()) {
        Box(Modifier.width(58.dp).height(chartHeight)) {
            Text("+ 盈余", color = green, fontSize = 9.sp,
                modifier = Modifier.align(Alignment.TopEnd).padding(top = 16.dp, end = 22.dp))
            Text("0", color = muted, fontSize = 10.sp,
                modifier = Modifier.align(Alignment.CenterEnd).padding(end = 22.dp))
            Text("- 支出", color = gold, fontSize = 9.sp,
                modifier = Modifier.align(Alignment.BottomEnd).padding(bottom = 16.dp, end = 22.dp))
        }
        Column(Modifier.weight(1f)) {
            Canvas(Modifier.fillMaxWidth().height(chartHeight)) {
                val zeroY = size.height / 2f
                drawLine(
                    color = border,
                    start = Offset(0f, zeroY),
                    end = Offset(size.width, zeroY),
                    strokeWidth = 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 7f))
                )
                val slot = size.width / points.size.coerceAtLeast(1)
                val barWidth = (slot * if (showAllDates) 0.46f else 0.58f).coerceAtLeast(3f)
                val radius = barWidth / 2f
                points.forEachIndexed { index, point ->
                    val centerX = slot * index + slot / 2f
                    val value = point.balanceMilli
                    if (value == 0L) return@forEachIndexed
                    val ratio = (abs(value).toDouble() / maxAbs.toDouble()).toFloat()
                    val barHeight = ratio * (size.height / 2f - 8.dp.toPx())
                    val positive = value > 0
                    val top = if (positive) zeroY - barHeight else zeroY
                    val brush = if (positive) {
                        Brush.verticalGradient(listOf(green.copy(alpha = 0.95f), green.copy(alpha = 0.38f)))
                    } else {
                        Brush.verticalGradient(listOf(gold.copy(alpha = 0.38f), gold.copy(alpha = 0.95f)))
                    }
                    val corners = if (positive) {
                        RoundRect(
                            left = centerX - barWidth / 2f,
                            top = top,
                            right = centerX + barWidth / 2f,
                            bottom = zeroY,
                            topLeftCornerRadius = CornerRadius(radius, radius),
                            topRightCornerRadius = CornerRadius(radius, radius),
                            bottomLeftCornerRadius = CornerRadius.Zero,
                            bottomRightCornerRadius = CornerRadius.Zero
                        )
                    } else {
                        RoundRect(
                            left = centerX - barWidth / 2f,
                            top = zeroY,
                            right = centerX + barWidth / 2f,
                            bottom = top + barHeight,
                            topLeftCornerRadius = CornerRadius.Zero,
                            topRightCornerRadius = CornerRadius.Zero,
                            bottomLeftCornerRadius = CornerRadius(radius, radius),
                            bottomRightCornerRadius = CornerRadius(radius, radius)
                        )
                    }
                    drawPath(Path().apply { addRoundRect(corners) }, brush = brush)
                }
            }
            Row(Modifier.fillMaxWidth()) {
                if (showAllDates) {
                    points.forEach { point ->
                        Text(
                            "${point.day.monthValue}/${point.day.dayOfMonth}",
                            color = dateColor,
                            fontSize = 9.sp,
                            maxLines = 1,
                            softWrap = false,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.weight(1f)
                        )
                    }
                } else {
                    val last = points.lastOrNull()?.day?.dayOfMonth ?: 1
                    val labels = listOf(1, 5, 10, 15, 20, 25, last).distinct()
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        labels.forEach { day ->
                            Text("$day", color = dateColor, fontSize = 9.sp, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun BalanceStatsScreen(vm: WalletViewModel) {
    val identity by vm.identity.collectAsStateWithLifecycle()
    val ops by vm.ledgerOps.collectAsStateWithLifecycle()
    val currency by vm.currencyName.collectAsStateWithLifecycle()
    val user = identity ?: return
    var monthOffset by remember { mutableStateOf(0) }
    val month = remember(monthOffset) { YearMonth.now().plusMonths(monthOffset.coerceAtMost(0).toLong()) }
    val points = remember(ops, month) {
        val end = if (month == YearMonth.now()) LocalDate.now() else month.atEndOfMonth()
        dailyBalances(ops, user.userId, month.atDay(1), end)
    }
    val changedDays = remember(ops, month) {
        val zone = ZoneId.systemDefault()
        ops.asSequence()
            .filter { op -> op.participants().any { it.userId == user.userId } }
            .map { op -> Instant.ofEpochMilli(op.occurredAt).atZone(zone).toLocalDate() }
            .filter { day -> YearMonth.from(day) == month }
            .toSet()
    }
    val rows = points.filter { it.day in changedDays }
    var drag by remember { mutableStateOf(0f) }

    Column(Modifier.fillMaxSize().background(AppColors.bg)) {
        PageHeader("余额统计", "左右滑动图表或点箭头换月", onBack = { vm.pop() })
        CardBox(
            modifier = Modifier
                .padding(horizontal = 20.dp)
                .pointerInput(monthOffset) {
                    detectHorizontalDragGestures(
                        onDragStart = { drag = 0f },
                        onDragEnd = {
                            if (drag < -70f && monthOffset < 0) monthOffset += 1
                            if (drag > 70f) monthOffset -= 1
                        }
                    ) { _, amount -> drag += amount }
                }
        ) {
            Text("${month.year}年${month.monthValue}月", fontWeight = FontWeight.Bold)
            BalanceChart(points, currency, showAllDates = false)
            Text("图表是每日结余；下面只列有收支变动的日期", color = AppColors.muted, style = MaterialTheme.typography.labelSmall)
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            if (rows.isEmpty()) {
                item { EmptyView("本月没有收支", "只有真实发生的流水才会出现在这里") }
            }
            items(rows, key = { it.day.toString() }) { p ->
                Surface(color = AppColors.card, shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${p.day.monthValue}月${p.day.dayOfMonth}日", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.weight(1f))
                        Text(Amounts.format(p.balanceMilli), color = if (p.balanceMilli < 0) AppColors.gold else AppColors.ink, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
        Surface(color = AppColors.card, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.IconButton(onClick = { monthOffset -= 1 }) {
                    Icon(Icons.Outlined.ChevronLeft, "上个月")
                }
                Text("${month.year}年${month.monthValue}月", modifier = Modifier.weight(1f), textAlign = TextAlign.Center, fontWeight = FontWeight.Bold)
                androidx.compose.material3.IconButton(onClick = { if (monthOffset < 0) monthOffset += 1 }, enabled = monthOffset < 0) {
                    Icon(Icons.Outlined.ChevronRight, "下个月")
                }
            }
        }
    }
}
