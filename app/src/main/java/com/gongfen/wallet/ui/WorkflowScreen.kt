package com.gongfen.wallet.ui

import com.gongfen.wallet.ui.theme.AppColors

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Assignment
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.text.KeyboardOptions
import com.gongfen.wallet.data.Amounts
import com.gongfen.wallet.data.ClaimStatus
import com.gongfen.wallet.data.TaskClaimEntity
import com.gongfen.wallet.data.TaskEntity
import com.gongfen.wallet.data.TaskRules
import com.gongfen.wallet.data.TaskStatus
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun WorkflowScreen(vm: WalletViewModel) {
    val identity by vm.identity.collectAsStateWithLifecycle()
    val tasks by vm.tasks.collectAsStateWithLifecycle()
    val claims by vm.taskClaims.collectAsStateWithLifecycle()
    val currency by vm.currencyName.collectAsStateWithLifecycle()
    val teamName by vm.teamName.collectAsStateWithLifecycle()
    val coverImage by vm.coverImage.collectAsStateWithLifecycle()
    val user = identity ?: return
    var tab by remember { mutableStateOf(0) }
    var showPublish by remember { mutableStateOf(false) }
    var settling by remember { mutableStateOf<Pair<TaskEntity, TaskClaimEntity>?>(null) }
    var cancelTarget by remember { mutableStateOf<TaskEntity?>(null) }

    LaunchedEffect(user.userId) {
        vm.refreshTasks(true)
        while (true) {
            delay(10_000)
            vm.refreshTasks(false)
        }
    }

    val open = tasks.filter { it.status == TaskStatus.OPEN }.sortedByDescending { it.createdAt }
    val myClaims = claims.filter { it.userId == user.userId }
        .sortedByDescending { it.claimedAt }
    val published = tasks.filter { it.publisherId == user.userId && it.status != TaskStatus.CANCELLED }
        .sortedByDescending { it.createdAt }

    BoxWithConstraints(Modifier.fillMaxSize().background(AppColors.bg)) {
        val viewportHeight = maxHeight
        val density = LocalDensity.current
        var headerHeightPx by remember { mutableIntStateOf(0) }
        val minimumCardHeight = (viewportHeight - with(density) { headerHeightPx.toDp() } - 42.dp)
            .coerceAtLeast(0.dp)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(Modifier.fillMaxWidth().onSizeChanged { headerHeightPx = it.height }
                .padding(horizontal = 20.dp, vertical = 14.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (vm.canGoBack()) {
                        IconButton(onClick = { vm.pop() }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Outlined.ArrowBack, "返回", modifier = Modifier.size(24.dp))
                        }
                    }
                    Text("工作流", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                        lineHeight = 28.sp)
                    if (!vm.isAdmin) {
                        androidx.compose.runtime.CompositionLocalProvider(
                            androidx.compose.material3.LocalMinimumInteractiveComponentSize provides 0.dp
                        ) {
                            IconButton(onClick = { showPublish = true }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Outlined.Add, "发布任务", tint = AppColors.green,
                                    modifier = Modifier.size(28.dp).offset(y = 1.dp))
                            }
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    if (vm.isAdmin) "管理员只读 · 管理员没有钱包" else "发布任务、领取悬赏、完成后结算",
                    color = AppColors.muted, style = MaterialTheme.typography.bodySmall
                )
            }
            Surface(color = AppColors.card, shape = RoundedCornerShape(26.dp)) {
                Column(Modifier.fillMaxWidth().heightIn(min = minimumCardHeight)) {
                    val members by vm.members.collectAsStateWithLifecycle()
                    WorkflowCommunityCard(teamName, currency, members.size.toString(), coverImage) {
                        vm.push(Route(R.COMMUNITIES))
                    }
                    Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        listOf("悬赏 ${open.size}", "我领取的 ${myClaims.size}", "我发布的 ${published.size}").forEachIndexed { index, label ->
                            Surface(
                                onClick = { tab = index },
                                color = Color.Transparent,
                                border = BorderStroke(0.7.dp, if (tab == index) AppColors.green else AppColors.border),
                                shape = RoundedCornerShape(50),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(label, color = if (tab == index) (if (com.gongfen.wallet.ui.theme.isDark) AppColors.green else AppColors.greenDeep) else AppColors.muted,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                    fontSize = 13.sp, fontWeight = FontWeight.Normal, lineHeight = 18.sp,
                                    modifier = Modifier.padding(vertical = 9.dp))
                            }
                        }
                    }
                    WorkflowSeam(selectedTab = tab)
                    when (tab) {
                        0 -> {
                            if (open.isEmpty()) {
                                Column(
                                    Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 34.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Icon(Icons.Outlined.Assignment, null, tint = AppColors.green,
                                        modifier = Modifier.size(24.dp))
                                    Text("还没有工作流", fontWeight = FontWeight.Bold,
                                        style = MaterialTheme.typography.titleLarge)
                                    Text("发布第一个任务，领取者完成后你来结算。",
                                        color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
                                    Spacer(Modifier.height(6.dp))
                                    if (!vm.isAdmin) {
                                        Button(
                                            onClick = { showPublish = true },
                                            shape = RoundedCornerShape(50),
                                            colors = ButtonDefaults.buttonColors(containerColor = AppColors.green),
                                            modifier = Modifier.width(166.dp).height(44.dp)
                                        ) {
                                            Text("发布任务", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                }
                            }
                            open.forEach { task ->
                                BountyCard(task, currency,
                                    onClaim = if (vm.isAdmin || task.publisherId == user.userId) null else ({ vm.claimTask(task.id) }),
                                    claimedCount = claims.count { it.taskId == task.id })
                                WorkflowSeam()
                            }
                        }
                        1 -> {
                            if (myClaims.isEmpty()) WorkflowEmptyMessage("还没领任务", "去悬赏里挑一个")
                            myClaims.forEach { claim ->
                                tasks.firstOrNull { it.id == claim.taskId }?.let { task ->
                                    BountyCard(task, currency, null, mine = true,
                                        claimedCount = claims.count { it.taskId == task.id })
                                    Box(Modifier.padding(horizontal = 18.dp)) { ClaimActions(task, claim, currency, vm) }
                                    WorkflowSeam()
                                }
                            }
                        }
                        2 -> {
                            if (published.isEmpty()) WorkflowEmptyMessage("还没发布任务", "点右上角 + 发布")
                            published.forEach { task ->
                                PublishedCard(task, claims.filter { it.taskId == task.id }, currency,
                                    onCancel = { cancelTarget = task }) { settling = task to it }
                                WorkflowSeam()
                            }
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }

    if (showPublish) {
        PublishTaskDialog(currency, vm) { showPublish = false }
    }
    settling?.let { (task, claim) ->
        SettleDialog(task, claim, currency, vm) { settling = null }
    }
    cancelTarget?.let { task ->
        AlertDialog(
            onDismissRequest = { cancelTarget = null },
            title = { Text("删除任务") },
            text = { Text("确定删除「${task.title}」？删除后不会出现在工作流里。") },
            confirmButton = {
                TextButton(onClick = {
                    vm.cancelTask(task.id)
                    cancelTarget = null
                }) { Text("删除", color = AppColors.danger) }
            },
            dismissButton = {
                TextButton(onClick = { cancelTarget = null }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun WorkflowEmptyMessage(title: String, detail: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 34.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        Text(detail, color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun WorkflowSeam(selectedTab: Int? = null) {
    val color = AppColors.muted.copy(alpha = 0.28f)
    Canvas(Modifier.fillMaxWidth().height(if (selectedTab == null) 1.dp else 10.dp)) {
        val seamY = size.height - 0.7.dp.toPx()
        val path = Path().apply {
            moveTo(0f, seamY)
            if (selectedTab != null) {
                val inset = 16.dp.toPx()
                val gap = 10.dp.toPx()
                val tabWidth = (size.width - 2 * inset - 2 * gap) / 3
                val center = inset + tabWidth / 2 + selectedTab * (tabWidth + gap)
                val half = 6.dp.toPx()
                lineTo(center - half, seamY)
                lineTo(center, 0.7.dp.toPx())
                lineTo(center + half, seamY)
            }
            lineTo(size.width, seamY)
        }
        drawPath(path, color, style = Stroke(
            width = 1.dp.toPx(), cap = StrokeCap.Round,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 4.dp.toPx()))
        ))
    }
}

@Composable
private fun BountyCard(
    task: TaskEntity,
    currency: String,
    onClaim: (() -> Unit)?,
    mine: Boolean = false,
    claimedCount: Int = 0
) {
    Column(
        Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 22.dp, bottom = 26.dp),
        verticalArrangement = Arrangement.Top
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(task.title, Modifier.weight(1f, fill = false).alignBy(LastBaseline), fontWeight = FontWeight.SemiBold,
                    fontSize = 18.sp, lineHeight = 24.sp)
                Text(task.publisherName.ifBlank { "成员" }, Modifier.alignBy(LastBaseline), color = AppColors.muted,
                    fontSize = 12.sp, lineHeight = 16.sp)
            }
            Surface(
                color = if (task.status == TaskStatus.OPEN) AppColors.greenSoft else AppColors.surfaceVariant,
                shape = RoundedCornerShape(50)
            ) {
                Text(
                    when (task.status) {
                        TaskStatus.OPEN -> "悬赏中"
                        TaskStatus.FULL -> "已领满"
                        TaskStatus.COMPLETED -> "已完成"
                        else -> "已撤回"
                    },
                    color = if (task.status == TaskStatus.OPEN) AppColors.greenDeep else AppColors.muted,
                    fontSize = 13.sp, lineHeight = 18.sp,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        TaskRewardDetails(task, currency, claimedCount)
        Spacer(Modifier.height(12.dp))
        Text(
            "总预算 ${Amounts.format(TaskRules.totalBudget(task.rewardMilli, task.requiredPeople))} $currency",
            color = AppColors.gold, fontSize = 13.sp, lineHeight = 19.sp
        )
        if (onClaim != null) {
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = onClaim,
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(containerColor = AppColors.green),
                modifier = Modifier.fillMaxWidth()
            ) { Text(if (mine) "已领取" else "领取任务") }
        }
    }
}

@Composable
private fun TaskRewardDetails(task: TaskEntity, currency: String, claimedCount: Int) {
    val amount = Amounts.format(task.rewardMilli)
    val split = amount.lastIndexOf('.')
    val integer = if (split >= 0) amount.substring(0, split) else amount
    val fraction = if (split >= 0) amount.substring(split) else ""
    Layout(
        modifier = Modifier.fillMaxWidth(),
        content = {
            Text(buildAnnotatedString {
                withStyle(SpanStyle(fontSize = 23.sp, fontWeight = FontWeight.Medium)) { append(integer) }
                withStyle(SpanStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium)) {
                    append(fraction)
                    append(" ")
                    append(currency)
                }
            }, lineHeight = 25.sp, maxLines = 1, softWrap = false)
            Text(formatMinutes(task.durationMinutes), fontSize = 15.sp,
                fontWeight = FontWeight.Medium, lineHeight = 25.sp, maxLines = 1, softWrap = false)
            Text("$claimedCount/${task.requiredPeople}", fontSize = 15.sp,
                fontWeight = FontWeight.Medium, lineHeight = 25.sp, maxLines = 1, softWrap = false)
            listOf("每人奖励", "任务时长", "人数").forEach { label ->
                Text(label, color = AppColors.muted, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1, softWrap = false)
            }
        }
    ) { measurables, constraints ->
        val gap = 20.dp.roundToPx()
        val values = measurables.take(3).map { it.measure(Constraints()) }
        val labels = measurables.drop(3).map { it.measure(Constraints()) }
        val positions = intArrayOf(0, values[0].width + gap,
            values[0].width + values[1].width + 2 * gap)
        val naturalWidth = (0..2).maxOf { index ->
            positions[index] + maxOf(values[index].width, labels[index].width)
        }
        val scale = minOf(1f, constraints.maxWidth.toFloat() / naturalWidth.coerceAtLeast(1))
        val valueBaseline = values.maxOf { it[LastBaseline] }
        val valueHeight = valueBaseline + values.maxOf { it.height - it[LastBaseline] }
        val labelBaseline = labels.maxOf { it[LastBaseline] }
        val labelHeight = labelBaseline + labels.maxOf { it.height - it[LastBaseline] }
        val labelTop = valueHeight + 2.dp.roundToPx()
        layout(constraints.maxWidth, kotlin.math.ceil((labelTop + labelHeight) * scale).toInt()) {
            values.forEachIndexed { index, value ->
                val x = kotlin.math.round(positions[index] * scale).toInt()
                value.placeRelativeWithLayer(x, kotlin.math.round((valueBaseline - value[LastBaseline]) * scale).toInt()) {
                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f)
                    scaleX = scale
                    scaleY = scale
                }
                labels[index].placeRelativeWithLayer(x,
                    kotlin.math.round((labelTop + labelBaseline - labels[index][LastBaseline]) * scale).toInt()) {
                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f)
                    scaleX = scale
                    scaleY = scale
                }
            }
        }
    }
}

@Composable
private fun ClaimActions(task: TaskEntity, claim: TaskClaimEntity, currency: String, vm: WalletViewModel) {
    when {
        claim.settledAt > 0 -> Text(
            "已结算 ${Amounts.format(claim.settlementMilli)} $currency · 实际 ${formatMinutes(claim.settlementMinutes)}",
            color = AppColors.greenDeep,
            style = MaterialTheme.typography.bodySmall
        )
        claim.completedAt > 0 -> Text("已完成，等待发布者结算", color = AppColors.gold, fontWeight = FontWeight.SemiBold)
        else -> {
            var confirm by remember(task.id, claim.claimedAt) { mutableStateOf(false) }
            Column(Modifier.fillMaxWidth()) {
                Button(onClick = { vm.completeTask(task.id) }, modifier = Modifier.fillMaxWidth()) { Text("完成任务") }
                TextButton(onClick = { confirm = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("放弃领取", color = AppColors.danger)
                }
            }
            if (confirm) AlertDialog(
                onDismissRequest = { confirm = false },
                title = { Text("放弃领取「${task.title}」？") },
                text = { Text("名额会开放给其他成员，你将无法凭这次领取结算。已做完请选“完成任务”。") },
                confirmButton = { TextButton(onClick = { confirm = false; vm.releaseTask(claim) }) {
                    Text("确认放弃", color = AppColors.danger)
                } },
                dismissButton = { TextButton(onClick = { confirm = false }) { Text("保留任务", color = AppColors.greenDeep) } }
            )
        }
    }
}

@Composable
private fun PublishedCard(
    task: TaskEntity,
    claims: List<TaskClaimEntity>,
    currency: String,
    onCancel: () -> Unit,
    onSettle: (TaskClaimEntity) -> Unit
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(task.title, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Text(
            "${task.requiredPeople} 人 · 每人 ${Amounts.format(task.rewardMilli)} $currency · ${formatMinutes(task.durationMinutes)}",
            color = AppColors.muted,
            style = MaterialTheme.typography.bodySmall
        )
        if (claims.isEmpty()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("还没人领取", color = AppColors.muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                if (task.status == TaskStatus.OPEN) {
                    TextButton(onClick = onCancel) { Text("删除任务", color = AppColors.danger) }
                }
            }
        }
        claims.forEach { claim ->
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(claim.name.ifBlank { claim.userId.take(8) }, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                when {
                    claim.settledAt > 0 -> Text("已结算 ${Amounts.format(claim.settlementMilli)}", color = AppColors.greenDeep, style = MaterialTheme.typography.labelSmall)
                    claim.completedAt > 0 -> FilledTonalButton(
                        onClick = { onSettle(claim) },
                        colors = ButtonDefaults.filledTonalButtonColors(containerColor = AppColors.greenSoft, contentColor = AppColors.greenDeep)
                    ) { Text("结算") }
                    else -> Text("未完成", color = AppColors.muted, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
private fun PublishTaskDialog(currency: String, vm: WalletViewModel, onDismiss: () -> Unit) {
    var title by remember { mutableStateOf("") }
    var duration by remember { mutableStateOf("60") }
    var reward by remember { mutableStateOf("") }
    var people by remember { mutableStateOf("1") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("发布任务") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { title = it.take(40) }, label = { Text("任务名称") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        duration,
                        { duration = it.filter(Char::isDigit).take(4) },
                        label = { Text("时长(分钟)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                    )
                    OutlinedTextField(
                        reward,
                        { reward = it.filter { c -> c.isDigit() || c == '.' }.take(10) },
                        label = { Text("每人奖励 $currency") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                    )
                }
                OutlinedTextField(
                    people,
                    { people = it.filter(Char::isDigit).take(2) },
                    label = { Text("需要人数") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )
                val r = ((reward.toDoubleOrNull() ?: 0.0) * 1000).toLong()
                val n = people.toIntOrNull() ?: 0
                Text("总预算 ${Amounts.format(TaskRules.totalBudget(r, n))} $currency", color = AppColors.gold, fontWeight = FontWeight.SemiBold)
            }
        },
        confirmButton = {
            Button(onClick = {
                val minutes = duration.toIntOrNull() ?: 0
                val r = ((reward.toDoubleOrNull() ?: 0.0) * 1000).toLong()
                val n = people.toIntOrNull() ?: 0
                if (title.isNotBlank() && TaskRules.validDuration(minutes) && r > 0 && TaskRules.validPeople(n)) {
                    vm.publishTask(title, minutes, r, n)
                    onDismiss()
                }
            }) { Text("发布") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun SettleDialog(task: TaskEntity, claim: TaskClaimEntity, currency: String, vm: WalletViewModel, onDismiss: () -> Unit) {
    var minutes by remember { mutableStateOf(task.durationMinutes.toString()) }
    val defaultAmount = TaskRules.defaultSettlement(task.rewardMilli, task.durationMinutes, minutes.toIntOrNull() ?: 0)
    var amount by remember { mutableStateOf(Amounts.format(defaultAmount)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("结算 · ${claim.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${task.title} · 每人奖励 ${Amounts.format(task.rewardMilli)} $currency", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    minutes,
                    {
                        minutes = it.filter(Char::isDigit).take(4)
                        amount = Amounts.format(TaskRules.defaultSettlement(task.rewardMilli, task.durationMinutes, minutes.toIntOrNull() ?: 0))
                    },
                    label = { Text("实际时长(分钟)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )
                OutlinedTextField(
                    amount,
                    { amount = it.filter { c -> c.isDigit() || c == '.' }.take(10) },
                    label = { Text("实际金额 $currency") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                )
                Text("金额上限 ${Amounts.format(task.rewardMilli)} $currency", color = AppColors.muted, style = MaterialTheme.typography.labelSmall)
            }
        },
        confirmButton = {
            Button(onClick = {
                val m = minutes.toIntOrNull() ?: 0
                val a = ((amount.toDoubleOrNull() ?: 0.0) * 1000).toLong()
                if (m in 1..task.durationMinutes && a in 1..task.rewardMilli) {
                    vm.settleTask(task.id, claim.userId, m, a)
                    onDismiss()
                }
            }) { Text("确认结算") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
fun WorkLogScreen(vm: WalletViewModel) {
    val identity by vm.identity.collectAsStateWithLifecycle()
    val tasks by vm.tasks.collectAsStateWithLifecycle()
    val claims by vm.taskClaims.collectAsStateWithLifecycle()
    val currency by vm.currencyName.collectAsStateWithLifecycle()
    val user = identity ?: return
    var tab by remember { mutableStateOf(0) }
    val published = tasks.filter { it.publisherId == user.userId && it.status == TaskStatus.COMPLETED }
    val completed = claims.filter { it.userId == user.userId && it.settledAt > 0 }

    LazyColumn(
        Modifier.fillMaxSize().background(com.gongfen.wallet.ui.theme.AppColors.bg),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 36.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item { PageHeader("我的工作日志", "发布过的和完成过的任务", onBack = { vm.pop() }) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("我发布的", "我完成的").forEachIndexed { index, label ->
                    Surface(
                        onClick = { tab = index },
                        color = if (tab == index) AppColors.green else AppColors.surfaceVariant,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            label,
                            color = if (tab == index) MaterialTheme.colorScheme.onPrimary else AppColors.muted,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            modifier = Modifier.padding(vertical = 9.dp)
                        )
                    }
                }
            }
        }
        if (tab == 0) {
            if (published.isEmpty()) {
                item { EmptyView("还没有发布记录", "任务全部结算后出现在这里") }
            } else {
                items(published, key = { it.id }) { task ->
                    CardBox {
                        Text(task.title, fontWeight = FontWeight.Bold)
                        Text("总预算 ${Amounts.format(TaskRules.totalBudget(task.rewardMilli, task.requiredPeople))} $currency · ${formatDate(task.updatedAt)}", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        } else {
            if (completed.isEmpty()) {
                item { EmptyView("还没有完成记录", "领取任务并结算后出现在这里") }
            } else {
                items(completed, key = { it.taskId }) { claim ->
                    val task = tasks.firstOrNull { it.id == claim.taskId }
                    CardBox {
                        Text(task?.title ?: "任务", fontWeight = FontWeight.Bold)
                        Text(
                            "实际 ${formatMinutes(claim.settlementMinutes)} · 结算 ${Amounts.format(claim.settlementMilli)} $currency · ${formatDate(claim.settledAt)}",
                            color = AppColors.muted,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }
    }
}

private fun formatMinutes(minutes: Int): String {
    if (minutes < 60) return "$minutes 分钟"
    val h = minutes / 60
    val m = minutes % 60
    return if (m == 0) "$h 小时" else "$h 小时 $m 分"
}

private fun formatDate(at: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(at))
