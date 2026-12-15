package com.gongfen.wallet.ui

import com.gongfen.wallet.ui.theme.AppColors

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gongfen.wallet.data.Amounts
import com.gongfen.wallet.data.Membership
import com.gongfen.wallet.data.TeamMemberEntity
import com.gongfen.wallet.ui.theme.*
import kotlin.math.roundToLong

@Composable
fun ReceiveScreen(vm: WalletViewModel) {
    val identity by vm.identity.collectAsStateWithLifecycle()
    val currency by vm.currencyName.collectAsStateWithLifecycle()
    val user = identity ?: return
    var tab by remember { mutableStateOf(0) }
    val inviteCode = vm.invite.collectAsStateWithLifecycle().value
    val context = LocalContext.current
    Column(
        Modifier.fillMaxSize().background(AppColors.bg).padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        PageHeader("收付款", if (tab == 0) "对方扫我，把 $currency 转给我" else "邀请加入社区", onBack = { vm.pop() })
        if (user.isAdmin) {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(AppColors.surfaceVariant).padding(4.dp)) {
                listOf("我的收款码", "加入码").forEachIndexed { index, label ->
                    Box(
                        Modifier.weight(1f).clip(RoundedCornerShape(11.dp))
                            .background(if (tab == index) AppColors.card else Color.Transparent)
                            .clickable { tab = index }
                            .padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(label, color = if (tab == index) AppColors.ink else AppColors.muted, fontWeight = if (tab == index) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
        } else {
            Spacer(Modifier.height(16.dp))
        }
        QrCard(if (tab == 0) vm.profileQrText() else vm.inviteQrText(), size = 280)
        Spacer(Modifier.height(14.dp))
        Text(user.name, style = MaterialTheme.typography.titleMedium)
        Text(user.userId, color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
        if (tab == 1) {
            Text("8 位加入码", color = AppColors.muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 12.dp))
            Text(inviteCode?.first ?: "生成中...", fontSize = 32.sp, fontWeight = FontWeight.Bold, letterSpacing = 5.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { inviteCode?.let { copyToClipboard(context, it.first) } }) { Text("复制加入码") }
                OutlinedButton(onClick = { vm.refreshInvite() }) { Text("刷新") }
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 10.dp)) {
                OutlinedButton(onClick = { copyToClipboard(context, vm.profileQrText()) }) { Text("复制二维码内容") }
                OutlinedButton(onClick = { vm.push(Route(R.SCAN)) }) { Text("去扫别人") }
            }
        }
        Spacer(Modifier.weight(1f))
        Text("收款码只带用户 ID，签名身份从 Worker 取并本地验签。", color = AppColors.muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 30.dp))
    }
}

@Composable
fun TransferScreen(vm: WalletViewModel, arg: String) {
    val members by vm.members.collectAsStateWithLifecycle()
    val balances by vm.balances.collectAsStateWithLifecycle()
    val identity by vm.identity.collectAsStateWithLifecycle()
    val balance by vm.myBalance.collectAsStateWithLifecycle()
    val creditLimit by vm.myCreditLimit.collectAsStateWithLifecycle()
    val currency by vm.currencyName.collectAsStateWithLifecycle()
    val user = identity ?: return
    var selectedId by remember(arg) { mutableStateOf(arg) }
    var amount by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    val selected = members.firstOrNull { it.userId == selectedId }
    val candidates = members.filter { it.userId != user.userId && !it.isAdmin }
    val available = balance + creditLimit

    if (user.isAdmin) {
        Column(Modifier.fillMaxSize().background(AppColors.bg).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text("管理员没有钱包", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text("不能转账收款。请让工人之间直接结算。", color = AppColors.muted)
            Spacer(Modifier.height(16.dp))
            GhostButton("返回") { vm.pop() }
        }
        return
    }

    if (selected == null) {
        LazyColumn(
            Modifier.fillMaxSize().background(AppColors.bg),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 30.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item { PageHeader("转账", "把 $currency 转给别人", onBack = { vm.pop() }) }
            item {
                CardBox {
                    Text("我的可用信用 ${Amounts.format(available)} $currency", fontWeight = FontWeight.Bold)
                    Text("余额 ${Amounts.format(balance)}，信用上限 ${Amounts.format(creditLimit)}。正数是欠账。", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (candidates.isEmpty()) item { EmptyView("团队里还没有别人") }
            items(candidates, key = { it.userId }) { member ->
                Surface(color = AppColors.card, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth().clickable { selectedId = member.userId }) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        MemberAvatar(member)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(member.name, fontWeight = FontWeight.SemiBold)
                            Text("${Membership.tier(member).label} · ${Amounts.format(balances[member.userId] ?: 0L)} $currency", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
                        }
                        Icon(Icons.Outlined.ChevronRight, null, tint = AppColors.muted)
                    }
                }
            }
            item {
                CardBox {
                    Text("扫对方收款码", fontWeight = FontWeight.Bold)
                    OutlinedButton(onClick = { vm.push(Route(R.SCAN)) }, shape = RoundedCornerShape(50)) {
                        Icon(Icons.Outlined.QrCodeScanner, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("扫一扫")
                    }
                }
            }
        }
        return
    }

    val milli = amount.toDoubleOrNull()?.let { (it * 1000).roundToLong() } ?: 0L

    Column(Modifier.fillMaxSize().background(AppColors.bg).padding(horizontal = 20.dp)) {
        PageHeader("转账", "零和清算，有借必有贷", onBack = { vm.pop() })
        Row(verticalAlignment = Alignment.CenterVertically) {
            MemberAvatar(selected, size = 52)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(selected.name, style = MaterialTheme.typography.titleMedium)
                Text(selected.userId, color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = { selectedId = "" }) { Text("换人", color = AppColors.muted) }
        }
        Spacer(Modifier.height(16.dp))
        Text("转多少 $currency", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                if (amount.isBlank()) "0.00" else amount,
                fontSize = 50.sp,
                fontWeight = FontWeight.Bold,
                color = if (milli > available) AppColors.danger else AppColors.ink
            )
            Text(" $currency", color = AppColors.muted, modifier = Modifier.padding(bottom = 9.dp))
        }
        Text("可用信用 ${Amounts.format(available)} $currency", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(note, { note = it.take(30) }, label = { Text("备注（可选）") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp))
        Spacer(Modifier.weight(1f))
        Keypad(
            onDigit = { digit ->
                amount = when {
                    digit == "." && amount.contains(".") -> amount
                    amount.contains(".") && amount.substringAfter(".").length >= 2 -> amount
                    amount == "0" && digit != "." -> digit
                    else -> amount + digit
                }
            },
            onBackspace = { amount = amount.dropLast(1) },
            onClear = { amount = "" }
        )
        Spacer(Modifier.height(10.dp))
        PrimaryButton("确认转 ${Amounts.format(milli)} $currency", enabled = milli > 0 && milli <= available) {
            vm.pay(selected.userId, milli, note)
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            Icon(Icons.Outlined.Lock, null, tint = AppColors.green, modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(4.dp))
            Text("ECDH + AES-256-GCM · 中转只看到密文", color = AppColors.muted, style = MaterialTheme.typography.labelSmall)
        }
        Spacer(Modifier.height(10.dp))
    }
}

@Composable
fun MemberAvatar(member: TeamMemberEntity, size: Int = 42) {
    Box(
        Modifier.size(size.dp).clip(CircleShape).background(if (member.isAdmin) AppColors.goldSoft else AppColors.greenSoft),
        contentAlignment = Alignment.Center
    ) {
        Text(
            member.name.take(1),
            color = if (member.isAdmin) AppColors.gold else AppColors.greenDeep,
            fontWeight = FontWeight.Bold,
            fontSize = (size / 2).sp
        )
    }
}

@Composable
fun Keypad(onDigit: (String) -> Unit, onBackspace: () -> Unit, onClear: () -> Unit) {
    val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf(".", "0", "⌫"))
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        rows.forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                row.forEach { key ->
                    Surface(
                        color = if (key == "⌫") AppColors.surfaceVariant else AppColors.card,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f).height(52.dp),
                        onClick = { if (key == "⌫") onBackspace() else onDigit(key) }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (key == "⌫") Icon(Icons.Outlined.Backspace, "退格", tint = AppColors.inkSoft)
                            else Text(key, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
        TextButton(onClick = onClear, modifier = Modifier.fillMaxWidth()) { Text("清零", color = AppColors.muted, style = MaterialTheme.typography.labelSmall) }
    }
}

@Composable
fun SuccessScreen(vm: WalletViewModel) {
    val info by vm.success.collectAsStateWithLifecycle()
    val currency by vm.currencyName.collectAsStateWithLifecycle()
    val progress = remember { Animatable(0f) }
    LaunchedEffect(info) { progress.animateTo(1f, tween(700, easing = FastOutSlowInEasing)) }
    val data = info ?: SuccessInfo("操作成功", 0, "", "")

    Box(Modifier.fillMaxSize().background(AppColors.bg), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(28.dp)) {
            Box(Modifier.size(130.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    drawCircle(GreenSoft, radius = size.minDimension / 2)
                    drawCircle(Green, radius = size.minDimension / 2, style = Stroke(width = 4.dp.toPx()))
                    val path = Path().apply {
                        val w = size.width
                        val h = size.height
                        moveTo(w * 0.28f, h * 0.52f)
                        lineTo(w * 0.44f, h * 0.68f)
                        lineTo(w * 0.73f, h * 0.36f)
                    }
                    drawPath(path, Green, style = Stroke(width = 8.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round), alpha = progress.value)
                }
            }
            Spacer(Modifier.height(18.dp))
            Text(data.title, style = MaterialTheme.typography.titleLarge)
            Text("${Amounts.format(data.amountMilli)} $currency", fontSize = 40.sp, fontWeight = FontWeight.Bold, color = AppColors.greenDeep)
            if (data.peer.isNotBlank()) Text("对象：${data.peer}", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
            if (data.note.isNotBlank()) Text(data.note, color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(26.dp))
            PrimaryButton("完成") { vm.popToRoot() }
        }
    }
}
