package com.gongfen.wallet.ui

import com.gongfen.wallet.ui.theme.AppColors

import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import java.io.ByteArrayOutputStream
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gongfen.wallet.data.Amounts
import com.gongfen.wallet.data.JobEntity
import com.gongfen.wallet.data.LedgerOpEntity
import com.gongfen.wallet.data.MemberTier
import com.gongfen.wallet.data.Membership
import com.gongfen.wallet.data.TeamMemberEntity
import com.gongfen.wallet.ui.theme.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val dateFmt = SimpleDateFormat("M月d日 HH:mm", Locale.CHINA)

@Composable
fun AdminHomeScreen(vm: WalletViewModel) {
    val identity by vm.identity.collectAsStateWithLifecycle()
    val members by vm.members.collectAsStateWithLifecycle()
    val jobs by vm.jobs.collectAsStateWithLifecycle()
    val ops by vm.ledgerOps.collectAsStateWithLifecycle()
    val inv by vm.invite.collectAsStateWithLifecycle()
    val coverImage by vm.coverImage.collectAsStateWithLifecycle()
    val teamName by vm.teamName.collectAsStateWithLifecycle()
    val currency by vm.currencyName.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val user = identity ?: return
    val workers = members.filter { !it.isAdmin }
    val recent = ops.take(4)

    LazyColumn(
        Modifier.fillMaxSize().background(AppColors.bg),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 100.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            CommunityHero(teamName, currency, "管理员", coverImage = coverImage) {
                vm.push(Route(R.COMMUNITIES))
            }
        }
        item {
            CardBox {
                Text("管理员没有钱包", fontWeight = FontWeight.Bold, color = AppColors.danger)
                Text("不能打工、不能发工资、不能转账收款；只能改工作和成员设置。工资由工人老板直接互付。", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AdminStat("工人", "${workers.size}", Modifier.weight(1f))
                AdminStat("工种", "${jobs.count { it.enabled }}", Modifier.weight(1f))
                AdminStat("流水", "${ops.size} 笔", Modifier.weight(1f))
            }
        }
        item {
            CardBox {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("邀请成员", fontWeight = FontWeight.Bold)
                        Text("8 位加入码，成员注册时输入", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
                        Text(inv?.first ?: "生成中...", fontSize = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
                    }
                    QrCard(vm.inviteQrText(), size = 100)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { inv?.let { copyToClipboard(context, it.first) } }) { Text("复制") }
                    OutlinedButton(onClick = { vm.refreshInvite() }) { Text("刷新") }
                }
            }
        }
        item {
            CardBox {
                Text("管理", fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AdminChip("工作流", Icons.Outlined.Work, Modifier.weight(1f)) { vm.push(Route(R.WORKFLOW)) }
                    AdminChip("成员", Icons.Outlined.Groups, Modifier.weight(1f)) { vm.push(Route(R.MEMBERS)) }
                    AdminChip("团队", Icons.Outlined.Tune, Modifier.weight(1f)) { vm.push(Route(R.TEAM_SETTINGS)) }
                    AdminChip("流水", Icons.Outlined.ReceiptLong, Modifier.weight(1f)) { vm.push(Route(R.LEDGER)) }
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("最近流水", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = { vm.push(Route(R.LEDGER)) }) { Text("全部", color = AppColors.muted) }
            }
        }
        if (recent.isEmpty()) {
            item { EmptyView("账本还是平的") }
        } else {
            items(recent, key = { it.id }) { op -> OpRow(op, null, currency, showAll = true) }
        }
    }
}

@Composable
private fun AdminStat(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(color = AppColors.card, shape = RoundedCornerShape(16.dp), modifier = modifier) {
        Column(Modifier.padding(14.dp)) {
            Text(label, color = AppColors.muted, style = MaterialTheme.typography.labelSmall)
            Text(value, fontWeight = FontWeight.Bold, fontSize = 20.sp)
        }
    }
}

fun perDayMilli(rateMilli: Long, rateMinutes: Int): Long =
    if (rateMinutes <= 0) 0 else rateMilli * 480L / rateMinutes

@Composable
fun CommunityHero(
    teamName: String,
    pointsName: String,
    role: String,
    compact: Boolean = false,
    coverImage: String = "",
    onClick: () -> Unit = {}
) {
    val bitmap = remember(coverImage) {
        if (coverImage.isBlank()) null else runCatching {
            BitmapFactory.decodeByteArray(Base64.decode(coverImage, Base64.DEFAULT), 0, Base64.decode(coverImage, Base64.DEFAULT).size)?.asImageBitmap()
        }.getOrNull()
    }
    Box(
        Modifier.fillMaxWidth().height(if (compact) 112.dp else 154.dp)
            .clip(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp, bottomStart = 0.dp, bottomEnd = 0.dp))
            .background(
                Brush.linearGradient(AppColors.heroGradient)
            )
            .clickable(onClick = onClick)
    ) {
        if (bitmap != null) {
            Image(bitmap, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        listOf(Color.Black.copy(alpha = 0.18f), Color.Black.copy(alpha = 0.58f))
                    )
                )
            )
        }
        Box(
            Modifier.size(if (compact) 96.dp else 128.dp).align(Alignment.TopEnd)
                .offset(x = 22.dp, y = (-26).dp)
                .background(Color.White.copy(alpha = 0.13f), CircleShape)
        )
        Column(Modifier.align(Alignment.BottomStart).padding(18.dp)) {
            Text(teamName, color = Color.White, fontSize = if (compact) 22.sp else 27.sp, fontWeight = FontWeight.Bold)
            Text("$pointsName · $role", color = Color.White.copy(alpha = 0.84f), style = MaterialTheme.typography.bodySmall)
            if (!compact) Text("点击切换社区  ›", color = Color.White.copy(alpha = 0.72f), style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun CommunitySwitchIcon(compact: Boolean = false) {
    Icon(
        painter = androidx.compose.ui.res.painterResource(com.gongfen.wallet.R.drawable.ic_community_switch),
        contentDescription = "切换社区",
        tint = Color.Unspecified,
        modifier = Modifier.width(if (compact) 28.dp else 34.dp).height(if (compact) 18.dp else 23.dp)
    )
}

@Composable
private fun CommunityCoverBadge(icon: Int, label: String) {
    val isMember = icon == com.gongfen.wallet.R.drawable.ic_community_member
    val resources = LocalContext.current.resources
    val density = androidx.compose.ui.platform.LocalDensity.current
    val textSizePx = with(density) { 12.sp.toPx() }
    val bitmap = remember(resources, icon) {
        BitmapFactory.decodeResource(resources, icon, BitmapFactory.Options().apply { inScaled = false })
    }
    val iconBounds = remember(bitmap) {
        var left = bitmap.width
        var top = bitmap.height
        var right = 0
        var bottom = 0
        for (y in 0 until bitmap.height) {
            for (x in 0 until bitmap.width) {
                if (android.graphics.Color.alpha(bitmap.getPixel(x, y)) > 16) {
                    left = minOf(left, x)
                    top = minOf(top, y)
                    right = maxOf(right, x + 1)
                    bottom = maxOf(bottom, y + 1)
                }
            }
        }
        if (right > left && bottom > top) android.graphics.Rect(left, top, right, bottom)
        else android.graphics.Rect(0, 0, bitmap.width, bitmap.height)
    }
    val paint = remember(textSizePx, isMember) {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            typeface = if (isMember) android.graphics.Typeface.create("sans-serif-light", android.graphics.Typeface.NORMAL)
                else android.graphics.Typeface.DEFAULT
            isFakeBoldText = false
            textSize = textSizePx
        }
    }
    val inkHeight = remember(textSizePx) {
        val referencePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            typeface = android.graphics.Typeface.DEFAULT
            textSize = textSizePx
        }
        android.graphics.Rect().also { referencePaint.getTextBounds("葫芦", 0, 2, it) }
            .height().coerceAtLeast(1).toFloat()
    }
    val textBounds = remember(label, paint) {
        android.graphics.Rect().also { paint.getTextBounds(label, 0, label.length, it) }
    }
    // Align actual glyph edges, including numeric glyphs and PNG transparent margins.
    val textScale = inkHeight / textBounds.height().coerceAtLeast(1)
    val textWidth = textBounds.width() * textScale
    val iconWidth = inkHeight * iconBounds.width() / iconBounds.height()
    val inset = with(density) { 8.dp.toPx() }
    val gap = with(density) { 5.dp.toPx() }
    val width = with(density) { (2 * inset + iconWidth + gap + textWidth).toDp() }
    val height = with(density) { (inkHeight + 10.dp.toPx()).toDp().coerceAtLeast(24.dp) }
    val imagePaint = remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG) }
    Surface(color = Color.Black.copy(alpha = 0.24f), shape = RoundedCornerShape(50)) {
        Canvas(Modifier.width(width).height(height).semantics { text = AnnotatedString(label) }) {
            val top = (size.height - inkHeight) / 2
            drawIntoCanvas { canvas ->
                val native = canvas.nativeCanvas
                val iconTop = top - if (isMember) 1f else 0f
                native.drawBitmap(bitmap, iconBounds,
                    android.graphics.RectF(inset, iconTop, inset + iconWidth, iconTop + inkHeight), imagePaint)
                native.save()
                native.translate(inset + iconWidth + gap, top)
                native.scale(textScale, textScale)
                native.drawText(label, -textBounds.left.toFloat(), -textBounds.top.toFloat(), paint)
                native.restore()
            }
        }
    }
}

@Composable
fun WorkflowCommunityCard(
    teamName: String,
    pointsName: String,
    role: String,
    coverImage: String,
    onClick: () -> Unit
) {
    val bitmap = remember(coverImage) {
        if (coverImage.isBlank()) null else runCatching {
            val bytes = Base64.decode(coverImage, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        }.getOrNull()
    }
    Box(
        Modifier.fillMaxWidth().height(178.dp)
            .background(Brush.linearGradient(AppColors.heroGradient))
    ) {
        if (bitmap != null) Image(bitmap, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
            listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f)))))
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth()
            .padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(teamName, color = Color.White, fontSize = 25.sp,
                lineHeight = 32.sp, fontWeight = FontWeight.SemiBold)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                CommunityCoverBadge(com.gongfen.wallet.R.drawable.ic_community_member, role)
                CommunityCoverBadge(com.gongfen.wallet.R.drawable.ic_community_points, pointsName)
                Spacer(Modifier.weight(1f))
                Box(Modifier.width(40.dp).height(24.dp).clickable(onClickLabel = "切换社区", onClick = onClick),
                    contentAlignment = Alignment.Center) {
                    CommunitySwitchIcon(compact = true)
                }
            }
        }
    }
}

@Composable
fun HomeScreen(vm: WalletViewModel) {
    val identity by vm.identity.collectAsStateWithLifecycle()
    val myMember by vm.myMember.collectAsStateWithLifecycle()
    val balance by vm.myBalance.collectAsStateWithLifecycle()
    val tier by vm.myTier.collectAsStateWithLifecycle()
    val creditLimit by vm.myCreditLimit.collectAsStateWithLifecycle()
    val currency by vm.currencyName.collectAsStateWithLifecycle()
    val teamName by vm.teamName.collectAsStateWithLifecycle()
    val coverImage by vm.coverImage.collectAsStateWithLifecycle()
    val ops by vm.ledgerOps.collectAsStateWithLifecycle()
    val user = identity ?: return

    val syncing by vm.syncing.collectAsStateWithLifecycle()
    val holds by vm.holds.collectAsStateWithLifecycle()
    val held = holds[user.userId] ?: 0L
    var pull by remember { mutableFloatStateOf(0f) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val maxPull = with(density) { 108.dp.toPx() }
    val stretchConnection = remember(maxPull) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || available.y >= 0f || pull <= 0f) return Offset.Zero
                val consumed = available.y.coerceAtLeast(-pull)
                pull += consumed
                return Offset(0f, consumed)
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || available.y <= 0f) return Offset.Zero
                pull = (pull + available.y * 0.44f).coerceAtMost(maxPull)
                return Offset(0f, available.y)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (pull <= 0f) return Velocity.Zero
                if (pull >= maxPull * 0.58f) vm.syncNow()
                try {
                    animate(pull, 0f, animationSpec = spring(dampingRatio = 0.68f, stiffness = 380f)) { value, _ ->
                        pull = value.coerceAtLeast(0f)
                    }
                } finally {
                    pull = 0f
                }
                return Velocity(0f, available.y)
            }
        }
    }
    LazyColumn(
        Modifier.fillMaxSize().background(AppColors.bg).nestedScroll(stretchConnection),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            WalletHomeHeader(
                teamName, coverImage, balance, tier, creditLimit, currency, held, syncing,
                myMember?.let { Membership.joinText(it) } ?: "未填", with(density) { pull.toDp() }
            ) { vm.push(Route(R.COMMUNITIES)) }
        }

        item {
            Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                PayTile(
                    title = "付款",
                    subtitle = "扫对方收款码",
                    icon = null,
                    modifier = Modifier.weight(1f)
                ) { vm.push(Route(R.SCAN)) }
                PayTile(
                    title = "收款",
                    subtitle = "出示我的收款码",
                    icon = Icons.Outlined.QrCode2,
                    modifier = Modifier.weight(1f)
                ) { vm.push(Route(R.RECEIVE)) }
            }
        }

        item {
            OutlinedButton(
                onClick = { vm.push(Route(R.TRANSFER)) },
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, AppColors.border),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = if (isDark) AppColors.green else AppColors.greenDeep),
                modifier = Modifier.padding(horizontal = 20.dp).fillMaxWidth().height(44.dp)
            ) {
                Icon(Icons.Outlined.SwapHoriz, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("转账", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        item { TransferNotice(vm, user.userId, ops) }
        item {
            Box(Modifier.padding(horizontal = 20.dp)) {
                BalanceStatsCard(ops, user.userId, currency) { vm.push(Route(R.BALANCE_STATS)) }
            }
        }
        item {
            CardBox(modifier = Modifier.padding(horizontal = 20.dp)) {
                MenuRow("全部历史记录", "查看每一笔收支流水", Icons.Outlined.ReceiptLong) {
                    vm.push(Route(R.LEDGER))
                }
            }
        }
    }
}

@Composable
private fun WalletHomeHeader(
    name: String,
    cover: String,
    balance: Long,
    tier: MemberTier,
    creditLimit: Long,
    currency: String,
    held: Long,
    syncing: Boolean,
    joined: String,
    stretch: androidx.compose.ui.unit.Dp,
    onSwitchCommunity: () -> Unit
) {
    val bitmap = remember(cover) {
        runCatching {
            val bytes = Base64.decode(cover, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        }.getOrNull()
    }
    val background = AppColors.bg
    val panelTop = if (isDark) Color(0xFF533823) else Color(0xFFD2B48C)
    val panelBottom = if (isDark) Color(0xFF3A2A1A) else Color(0xFFFFF1DE)
    val balanceInk = if (isDark) Color(0xFFFFF8F0) else AppColors.ink
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val coverWidth = maxWidth
        val scale = (coverWidth / 406.dp).coerceIn(0.78f, 1.35f)
        val coverHeight = 348.dp * scale + stretch
        val titleOffset = 174.dp * scale + stretch
        val panelTopOffset = titleOffset + 57.dp
        Box(Modifier.fillMaxWidth().height(coverHeight).clip(RoundedCornerShape(0.dp))
            .background(Brush.linearGradient(AppColors.heroGradient))) {
            if (bitmap != null) {
                Image(bitmap, null, Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop)
            }
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                0f to Color.Black.copy(alpha = 0.33f),
                0.16f to Color.Transparent,
                0.46f to Color.Black.copy(alpha = 0.12f),
                0.73f to Color.Black.copy(alpha = 0.45f),
                1f to background
            )))
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            Spacer(Modifier.height(titleOffset))
            Row(
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(name, Modifier.weight(1f), color = Color.White, fontSize = 27.sp,
                    fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                IconButton(onClick = onSwitchCommunity) {
                    CommunitySwitchIcon()
                }
            }
            Spacer(Modifier.height(9.dp))
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(panelBottom)) {
                if (bitmap != null) {

                    Box(Modifier.fillMaxWidth().height(112.dp).clip(RoundedCornerShape(0.dp))) {
                        Image(
                            bitmap, null,
                            Modifier.align(Alignment.TopCenter)
                                .offset(y = -panelTopOffset)
                                .wrapContentSize(Alignment.TopCenter, unbounded = true)
                                .requiredSize(coverWidth, coverHeight)
                                .blur(20.dp, BlurredEdgeTreatment.Rectangle),
                            contentScale = ContentScale.Crop
                        )
                        Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                            0f to panelTop.copy(alpha = 0.89f), 0.62f to panelBottom.copy(alpha = 0.95f), 1f to panelBottom
                        )))
                    }
                }
                Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(when {
                    syncing -> "正在同步…"
                    stretch >= 62.64.dp -> "松开同步"
                    stretch > 8.dp -> "下拉同步"
                    else -> "当前余额 · $currency"
                }, modifier = Modifier.weight(1f), color = balanceInk, fontSize = 13.sp)
                    Spacer(Modifier.weight(1f))
                    TierBadge(tier)
                }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val amount = Amounts.format(balance)
                    Column(Modifier.weight(1f)) {
                        Text(amount, color = if (balance < 0) AppColors.danger else balanceInk,
                            fontSize = when { amount.length > 10 -> 24.sp; amount.length > 7 -> 32.sp; else -> 44.sp },
                            fontWeight = FontWeight.SemiBold, letterSpacing = (-1).sp)
                        Text("可用 ${Amounts.format(balance + creditLimit - held)} $currency", color = balanceInk,
                            style = MaterialTheme.typography.bodyMedium)
                        if (held > 0) Text("结算预留 ${Amounts.format(held)}", color = AppColors.gold,
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (syncing) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp), color = AppColors.greenDeep)
                HorizontalDivider(Modifier.padding(vertical = 10.dp), color = AppColors.border)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    HomeInfo("信用额度", "${Amounts.format(creditLimit)} $currency", Modifier.weight(1.8f))
                    HomeInfo("加入时间", joined, Modifier.weight(1f))
                }
                }
            }
        }
    }
}

@Composable
private fun HomeInfo(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
        Text(value, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium, maxLines = 2)
    }
}

@Composable
private fun PayTile(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector?,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(onClick = onClick, color = AppColors.card, shape = RoundedCornerShape(20.dp), modifier = modifier.heightIn(min = 102.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(AppColors.greenSoft),
                contentAlignment = Alignment.Center
            ) {
                if (icon != null) {
                    Icon(icon, null, tint = AppColors.greenDeep, modifier = Modifier.size(24.dp))
                } else {
                    val tint = AppColors.greenDeep
                    Canvas(Modifier.size(24.dp)) {
                        val inset = size.width * 0.12f
                        val edge = size.width - inset
                        val arm = size.width * 0.22f
                        val stroke = 2.dp.toPx()
                        for (x in listOf(inset, edge)) {
                            for (y in listOf(inset, edge)) {
                                val corner = Offset(x, y)
                                drawLine(tint, corner, Offset(x + if (x == inset) arm else -arm, y), stroke)
                                drawLine(tint, corner, Offset(x, y + if (y == inset) arm else -arm), stroke)
                            }
                        }
                        drawLine(tint, Offset(inset, center.y), Offset(edge, center.y), stroke)
                    }
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text(subtitle, color = AppColors.muted, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun StartWorkSheet(
    vm: WalletViewModel,
    jobs: List<JobEntity>,
    members: List<TeamMemberEntity>,
    selfId: String,
    presetJobId: String?,
    onDismiss: () -> Unit
) {
    val enabled = jobs.filter { it.enabled }
    var selectedJob by remember(presetJobId) { mutableStateOf(presetJobId ?: enabled.firstOrNull()?.id.orEmpty()) }
    LaunchedEffect(enabled) {
        if (selectedJob.isBlank() || enabled.none { it.id == selectedJob }) {
            selectedJob = ""
        }
    }
    val balances by vm.balances.collectAsStateWithLifecycle()
    val holds by vm.holds.collectAsStateWithLifecycle()
    val payers = members.filter { it.userId != selfId && !it.isAdmin && it.encPub.isNotBlank() }
    var selectedPayers by remember { mutableStateOf(setOf<String>()) }
    val currency by vm.currencyName.collectAsStateWithLifecycle()
    LaunchedEffect(payers) { selectedPayers = selectedPayers.intersect(payers.map { it.userId }.toSet()) }
    val job = enabled.firstOrNull { it.id == selectedJob }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("开工", fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("选工作", fontWeight = FontWeight.SemiBold)
                if (enabled.isEmpty()) {
                    Text("还没有可用工种，请先发布工作", color = AppColors.muted)
                }
                enabled.forEach { item ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                            .background(if (selectedJob == item.id) AppColors.greenSoft else AppColors.surfaceVariant)
                            .clickable { selectedJob = item.id }
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = selectedJob == item.id, onClick = { selectedJob = item.id })
                        Text(item.emoji, fontSize = 20.sp)
                        Spacer(Modifier.width(6.dp))
                        Column {
                            Text(item.name, fontWeight = FontWeight.SemiBold)
                            Text("每天(8H) ${Amounts.format(perDayMilli(item.rateMilli, item.rateMinutes))} $currency", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text("谁给工资（可多选，平摊）", fontWeight = FontWeight.SemiBold)
                if (payers.isEmpty()) {
                    Text("暂无可付款成员，请同步成员资料", color = AppColors.danger, style = MaterialTheme.typography.bodySmall)
                }
                payers.forEach { member ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                            .clickable {
                                selectedPayers = if (member.userId in selectedPayers) selectedPayers - member.userId else selectedPayers + member.userId
                            }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = member.userId in selectedPayers,
                            onCheckedChange = { checked ->
                                selectedPayers = if (checked) selectedPayers + member.userId else selectedPayers - member.userId
                            }
                        )
                        Column(Modifier.weight(1f)) {
                            Text(member.name, fontWeight = FontWeight.SemiBold)
                            Text(
                                "${Membership.tier(member).label} · 可用 ${Amounts.format((balances[member.userId] ?: 0L) + Membership.creditLimitMilli(member) - (holds[member.userId] ?: 0L))} $currency",
                                color = AppColors.muted,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
                if (job != null) {
                    Text(
                        "预估：每天(8H) ${Amounts.format(perDayMilli(job.rateMilli, job.rateMinutes))} $currency，按实际计时折算，工资由选中的老板平摊。",
                        color = AppColors.muted,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val target = job ?: return@Button
                    vm.startTimer(target, selectedPayers.toList())
                    onDismiss()
                },
                enabled = job != null && selectedPayers.isNotEmpty()
            ) { Text("开始计时") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
fun QuickAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Column(
        Modifier.clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(horizontal = 2.dp, vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier.size(40.dp).clip(RoundedCornerShape(13.dp)).background(Color.White.copy(alpha = 0.15f)),
            contentAlignment = Alignment.Center
        ) { Icon(icon, label, tint = Color.White, modifier = Modifier.size(21.dp)) }
        Spacer(Modifier.height(3.dp))
        Text(label, color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun AdminChip(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(onClick = onClick, color = AppColors.surfaceVariant, shape = RoundedCornerShape(12.dp), modifier = modifier) {
        Column(Modifier.padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, tint = AppColors.greenDeep, modifier = Modifier.size(20.dp))
            Text(label, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 2.dp))
        }
    }
}

@Composable
private fun StatChip(label: String, value: String) {
    Surface(color = Color.White.copy(alpha = 0.13f), shape = RoundedCornerShape(50)) {
        Text("$label $value", color = Color.White, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp))
    }
}

@Composable
fun TierBadge(tier: MemberTier, onDark: Boolean = false) {
    val color = when (tier) {
        MemberTier.FOUNDER -> AppColors.gold
        MemberTier.VIP -> Blue
        MemberTier.NEW -> if (onDark) Color.White.copy(alpha = 0.7f) else AppColors.muted
    }
    Surface(color = if (onDark) Color.White.copy(alpha = 0.15f) else color.copy(alpha = 0.12f), shape = RoundedCornerShape(50)) {
        Text(
            tier.label,
            color = if (onDark) Color.White else color,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
        )
    }
}

@Composable
fun OpRow(op: LedgerOpEntity, myId: String?, currency: String, showAll: Boolean = false) {
    val myDelta = op.participants().firstOrNull { it.userId == myId }?.deltaMilli
    Surface(color = AppColors.card, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(AppColors.greenSoft), contentAlignment = Alignment.Center) {
                    Icon(
                        if (op.kind == "WORK") Icons.Outlined.Work else Icons.Outlined.SwapHoriz,
                        null, tint = AppColors.greenDeep, modifier = Modifier.size(19.dp)
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(op.title, fontWeight = FontWeight.SemiBold)
                    Text(dateFmt.format(Date(op.occurredAt)), color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
                }
                if (myDelta != null) {
                    Text(
                        (if (myDelta > 0) "+" else "") + Amounts.format(myDelta),
                        color = if (myDelta > 0) AppColors.danger else AppColors.greenDeep,
                        fontWeight = FontWeight.Bold
                    )
                } else if (showAll) {
                    Text(Amounts.format(op.totalMilli), color = AppColors.muted, fontWeight = FontWeight.Bold)
                }
            }
            if (op.participants().isNotEmpty() && (showAll || op.kind == "WORK")) {
                Spacer(Modifier.height(6.dp))
                Text(
                    op.participants().joinToString("  ") { "${it.name} ${if (it.deltaMilli > 0) "+" else ""}${Amounts.format(it.deltaMilli)}" },
                    color = AppColors.muted,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            if (op.note.isNotBlank()) {
                Text(op.note, color = AppColors.muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 3.dp))
            }
        }
    }
}

@Composable
fun MeScreen(vm: WalletViewModel) {
    val identity by vm.identity.collectAsStateWithLifecycle()
    val teamName by vm.teamName.collectAsStateWithLifecycle()
    val user = identity ?: return

    LazyColumn(
        Modifier.fillMaxSize().background(AppColors.bg),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 100.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { PersonalHeader(user, vm) }
        item {
            Text("我的社区", Modifier.padding(top = 6.dp), style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold)
        }
        items(user.memberships, key = { it.teamId }) { membership ->
            val summary = communitySummary(vm, user, membership)
            Surface(
                onClick = { vm.push(Route(R.COMMUNITY_PROFILE, membership.teamId)) },
                shape = RoundedCornerShape(20.dp),
                color = AppColors.card
            ) {
                Column(Modifier.fillMaxWidth()) {
                    CommunityProfileCover(summary.cover)
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(summary.name, style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold)
                            Text("声望 · ${summary.reputation}", color = AppColors.gold,
                                style = MaterialTheme.typography.bodySmall)
                        }
                        Icon(Icons.Outlined.ChevronRight, null, tint = AppColors.muted,
                            modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
        if (user.isAdmin) {
            item {
                CardBox {
                    Text("管理员菜单", fontWeight = FontWeight.Bold)
                    MenuRow("工作流管理", "发布任务、看工作日志", Icons.Outlined.Work) { vm.push(Route(R.WORKFLOW)) }
                    MenuRow("成员管理", "加入时间、开荒元老、信用", Icons.Outlined.Groups) { vm.push(Route(R.MEMBERS)) }
                    MenuRow("团队设置", "积分名称、邀请码、清空余额", Icons.Outlined.Tune) { vm.push(Route(R.TEAM_SETTINGS)) }
                }
            }
        }
        item {
            CardBox {
                MenuRow("管理社区", "当前 $teamName · 切换/加入社区", Icons.Outlined.Groups) { vm.push(Route(R.COMMUNITIES)) }
                MenuRow("我的工作日志", "我发布的任务与完成记录", Icons.Outlined.History) { vm.push(Route(R.WORKLOG)) }
                MenuRow("全部流水", "零和账本的每一笔", Icons.Outlined.ReceiptLong) { vm.push(Route(R.LEDGER)) }
                MenuRow("安全与恢复", "恢复码、换机、加密备份", Icons.Outlined.Key) { vm.push(Route(R.SECURITY)) }
                MenuRow("设置", "音效、震动、通知、中转、数据", Icons.Outlined.Settings) { vm.push(Route(R.SETTINGS)) }
            }
        }
    }
}

@Composable
private fun MenuRow(title: String, subtitle: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(AppColors.surfaceVariant), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = AppColors.greenDeep, modifier = Modifier.size(19.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
        }
        Icon(Icons.Outlined.ChevronRight, null, tint = AppColors.muted)
    }
}

@Composable
fun LedgerScreen(vm: WalletViewModel) {
    val ops by vm.ledgerOps.collectAsStateWithLifecycle()
    val user = vm.identity.collectAsStateWithLifecycle().value
    val currency by vm.currencyName.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var mine by rememberSaveable { mutableStateOf(!vm.isAdmin) }
    val visible = remember(ops, mine, user?.userId) {
        if (!mine) ops else ops.filter { op -> op.participants().any { it.userId == user?.userId } }
    }
    val scope = rememberCoroutineScope()
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) {
            scope.launch {
                val saved = withContext(Dispatchers.IO) {
                    runCatching {
                        checkNotNull(context.contentResolver.openOutputStream(uri)).use {
                            it.write(vm.csv().toByteArray(Charsets.UTF_8))
                        }
                    }.isSuccess
                }
                vm.snack(if (saved) "CSV 已导出" else "导出失败，请检查保存位置")
            }
        }
    }
    LazyColumn(
        Modifier.fillMaxSize().background(AppColors.bg),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            PageHeader(
                "账本",
                if (mine) "与我有关的收支" else "社区全部流水",
                onBack = if (vm.canGoBack()) ({ vm.pop() }) else null,
                action = {
                    if (vm.isAdmin) IconButton(onClick = { export.launch("工分流水.csv") }) { Icon(Icons.Outlined.FileDownload, "导出 CSV") }
                }
            )
        }
        if (!vm.isAdmin) item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = mine, onClick = { mine = true }, label = { Text("我的收支") })
                FilterChip(selected = !mine, onClick = { mine = false }, label = { Text("社区全部") })
            }
        }
        if (visible.isEmpty()) item {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(if (mine) "暂无个人收支" else "暂无社区流水", color = AppColors.muted)
                TextButton(onClick = vm::syncNow) { Text("同步账本", color = AppColors.greenDeep) }
            }
        }
        items(visible, key = { it.id }) { op -> OpRow(op, user?.userId, currency, showAll = true) }
    }
}

@Composable
fun JobsScreen(vm: WalletViewModel) {
    val jobs by vm.jobs.collectAsStateWithLifecycle()
    val members by vm.members.collectAsStateWithLifecycle()
    val identity by vm.identity.collectAsStateWithLifecycle()
    val currency by vm.currencyName.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<JobEntity?>(null) }
    var showAdd by remember { mutableStateOf(false) }
    val sessions by vm.sessions.collectAsStateWithLifecycle()
    val unpaid = sessions.filter { it.status == "UNPAID" && it.id == "WORK-${identity?.teamId}-${identity?.userId}-${it.startedAt}" }
    var startJob by remember { mutableStateOf<JobEntity?>(null) }
    val user = identity ?: return
    LazyColumn(
        Modifier.fillMaxSize().background(AppColors.bg),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            PageHeader(
                "工作",
                "不同工种对应积分 · 所有成员都能发布 · 按 8H 一天折算",
                onBack = if (vm.canGoBack()) ({ vm.pop() }) else null,
                action = {
                    IconButton(onClick = { showAdd = true }) { Icon(Icons.Outlined.Add, "发布工作") }
                }
            )
        }
        if (unpaid.isNotEmpty()) item {
            Text("待结算 · ${unpaid.size} 笔", color = AppColors.gold, fontWeight = FontWeight.Bold)
            Text("工时已保存，尚未计入余额。付款方额度恢复后可重试，不影响继续开工。",
                color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
        }
        items(unpaid, key = { "unpaid-" + it.id }) { row ->
            val ids = remember(row.payerIdsJson) {
                runCatching { com.gongfen.wallet.data.JsonCodec.json.decodeFromString<List<String>>(row.payerIdsJson) }
                    .getOrDefault(emptyList())
            }
            CardBox {
                Text("${row.jobName} · ${Amounts.format(row.pointsMilli)} $currency", fontWeight = FontWeight.Bold)
                Text(dateFmt.format(Date(row.endedAt)) + " · " +
                    com.gongfen.wallet.timer.TimeMath.formatDuration(row.activeMs), color = AppColors.muted)
                Text("付款人：" + ids.joinToString("、") { id -> members.find { it.userId == id }?.name ?: id })
                OutlinedButton(onClick = { vm.retryWork(row) }) { Text("重试结算", color = AppColors.greenDeep) }
            }
        }
        items(jobs, key = { it.id }) { job ->
            Surface(color = AppColors.card, shape = RoundedCornerShape(18.dp), modifier = Modifier.clickable { editing = job }) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(44.dp).clip(RoundedCornerShape(13.dp)).background(if (job.enabled) AppColors.greenSoft else AppColors.tileOff), contentAlignment = Alignment.Center) {
                        Text(job.emoji, fontSize = 21.sp)
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(job.name, fontWeight = FontWeight.SemiBold)
                        Text("每天(8H) ${Amounts.format(perDayMilli(job.rateMilli, job.rateMinutes))} $currency", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
                    }
                    if (!vm.isAdmin) {
                        FilledTonalButton(
                            onClick = { startJob = job },
                            enabled = job.enabled,
                            colors = ButtonDefaults.filledTonalButtonColors(containerColor = AppColors.greenSoft, contentColor = AppColors.greenDeep),
                            shape = RoundedCornerShape(50)
                        ) { Text(if (job.enabled) "开始" else "已停用") }
                    }
                }
            }
        }
        item { PrimaryButton("发布工作") { showAdd = true } }
    }
    if (showAdd || editing != null) {
        JobEditorDialog(
            initial = editing,
            currency = currency,
            onDismiss = { showAdd = false; editing = null },
            onSave = { vm.saveJob(it); showAdd = false; editing = null },
            onDelete = { vm.deleteJob(it); showAdd = false; editing = null }
        )
    }
    startJob?.let { job ->
        StartWorkSheet(vm, jobs, members, user.userId, job.id, onDismiss = { startJob = null })
    }
}

@Composable
private fun JobEditorDialog(
    initial: JobEntity?,
    currency: String,
    onDismiss: () -> Unit,
    onSave: (JobEntity) -> Unit,
    onDelete: (String) -> Unit
) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var emoji by remember { mutableStateOf(initial?.emoji ?: "🧰") }
    var amount by remember { mutableStateOf(initial?.let { Amounts.format(perDayMilli(it.rateMilli, it.rateMinutes)) } ?: "240.00") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "发布工作" else "编辑工作") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(emoji, { emoji = it.take(2) }, label = { Text("图标") }, singleLine = true)
                OutlinedTextField(name, { name = it }, label = { Text("工作名") }, singleLine = true)
                OutlinedTextField(
                    amount,
                    { amount = it.filter { c -> c.isDigit() || c == '.' }.take(10) },
                    label = { Text("每天(8H)给多少 $currency") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                )
                Text("所有成员都能发布工作；积分统一按 8H 一天折算。例：洗碗 240 $currency/8H。", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            Button(onClick = {
                val rate = ((amount.toDoubleOrNull() ?: 0.0) * 1000).toLong()
                if (name.isNotBlank() && rate > 0) {
                    onSave(
                        JobEntity(
                            id = initial?.id ?: java.util.UUID.randomUUID().toString(),
                            name = name.trim(),
                            emoji = emoji.ifBlank { "🧰" },
                            rateMilli = rate,
                            rateMinutes = 480,
                            enabled = true,
                            sortOrder = initial?.sortOrder ?: 0,
                            version = System.currentTimeMillis()
                        )
                    )
                }
            }) { Text("保存") }
        },
        dismissButton = {
            Row {
                if (initial != null) TextButton(onClick = { onDelete(initial.id) }) { Text("删除", color = AppColors.danger) }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        }
    )
}

@Composable
fun MembersScreen(vm: WalletViewModel) {
    val members by vm.members.collectAsStateWithLifecycle()
    val workers = members.filter { !it.isAdmin }
    val balances by vm.balances.collectAsStateWithLifecycle()
    val currency by vm.currencyName.collectAsStateWithLifecycle()
    val inv by vm.invite.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LazyColumn(
        Modifier.fillMaxSize().background(AppColors.bg),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item { PageHeader("成员管理", "加入时间决定声望和信用", onBack = { vm.pop() }) }
        item {
            CardBox {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("邀请加入", fontWeight = FontWeight.Bold)
                        Text("8 位加入码", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
                        Text(inv?.first ?: "生成中...", fontSize = 26.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
                    }
                    QrCard(vm.inviteQrText(), size = 92)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { inv?.let { copyToClipboard(context, it.first) } }) { Text("复制") }
                    OutlinedButton(onClick = { vm.refreshInvite() }) { Text("换一个") }
                }
            }
        }
        items(workers, key = { it.userId }) { member ->
            val balance = balances[member.userId] ?: 0L
            Surface(color = AppColors.card, shape = RoundedCornerShape(18.dp), modifier = Modifier.clickable { vm.push(Route(R.PROFILE, member.userId)) }) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(42.dp).clip(CircleShape).background(if (member.isAdmin) AppColors.goldSoft else AppColors.greenSoft), contentAlignment = Alignment.Center) {
                        Text(member.name.take(1), color = if (member.isAdmin) AppColors.gold else AppColors.greenDeep, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(member.name, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.width(6.dp))
                            TierBadge(Membership.tier(member))
                        }
                        Text(
                            "${Membership.joinText(member)} · 余额 ${Amounts.format(balance)}",
                            color = AppColors.muted,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Icon(Icons.Outlined.ChevronRight, null, tint = AppColors.muted)
                }
            }
        }
    }
}

@Composable
fun ProfileScreen(vm: WalletViewModel, userId: String) {
    val identity by vm.identity.collectAsStateWithLifecycle()
    val user = identity
    if (user != null && user.userId == userId) {
        PersonalProfileScreen(user, vm)
        return
    }
    val members by vm.members.collectAsStateWithLifecycle()
    val balances by vm.balances.collectAsStateWithLifecycle()
    val currency by vm.currencyName.collectAsStateWithLifecycle()
    val target = members.firstOrNull { it.userId == userId }
    if (target == null) {
        Box(Modifier.fillMaxSize().background(AppColors.bg)) { EmptyView("成员不存在") }
        return
    }
    val me = identity
    val isSelf = target.userId == me?.userId
    val canEdit = isSelf || vm.isAdmin
    var name by remember(target.userId) { mutableStateOf(target.name) }
    var bio by remember(target.userId) { mutableStateOf(target.bio) }
    var year by remember(target.userId) { mutableStateOf(if (target.joinYear > 0) target.joinYear.toString() else "") }
    var month by remember(target.userId) { mutableStateOf(if (target.joinMonth in 1..12) target.joinMonth.toString() else "") }
    var founder by remember(target.userId) { mutableStateOf(target.founder) }
    val tier = Membership.tier(target)
    val balance = balances[target.userId] ?: 0L

    LazyColumn(
        Modifier.fillMaxSize().background(AppColors.bg),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 36.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item { PageHeader("个人档案", if (isSelf) "我的档案" else target.name, onBack = { vm.pop() }) }
        item {
            CardBox {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(64.dp).clip(CircleShape).background(if (target.isAdmin) AppColors.goldSoft else AppColors.greenSoft), contentAlignment = Alignment.Center) {
                        Text(target.name.take(1), color = if (target.isAdmin) AppColors.gold else AppColors.greenDeep, fontWeight = FontWeight.Bold, fontSize = 26.sp)
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(target.name, style = MaterialTheme.typography.titleLarge)
                            Spacer(Modifier.width(6.dp))
                            if (target.isAdmin) {
                                Surface(color = AppColors.goldSoft, shape = RoundedCornerShape(50)) {
                                    Text("管理员", color = AppColors.gold, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
                                }
                            } else {
                                TierBadge(tier)
                            }
                        }
                        Text(if (isSelf) "这是你" else if (target.isAdmin) "管理员 · 无钱包" else Membership.joinText(target), color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
                        if (target.bio.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(target.bio, color = AppColors.inkSoft, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                if (target.isAdmin) {
                    Text("管理员没有钱包，不参与余额、排行榜和信用体系，只能改设置。", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ProfileStat("余额", "${Amounts.format(balance)} $currency")
                        ProfileStat("信用上限", "${Amounts.format(Membership.creditLimitMilli(tier))} $currency")
                        ProfileStat("加入", Membership.joinText(target))
                    }
                    Text("在会时长：${Membership.tenureText(target)}", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
                }
                Text(target.userId, color = AppColors.muted, style = MaterialTheme.typography.labelSmall)
            }
        }
        if (!isSelf && !target.isAdmin && !vm.isAdmin) {
            item {
                PrimaryButton("转 $currency 给 ${target.name}") {
                    vm.push(Route(R.TRANSFER, target.userId))
                }
            }
        }
        if (canEdit) {
            item {
                CardBox {
                    Text("编辑档案", fontWeight = FontWeight.Bold)
                    OutlinedTextField(name, { name = it }, label = { Text("名字") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(bio, { bio = it.take(120) }, label = { Text("个人简介（可空）") }, modifier = Modifier.fillMaxWidth(), maxLines = 3)
                    if (!target.isAdmin) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                year, { year = it.filter(Char::isDigit).take(4) },
                                label = { Text("加入年份") }, singleLine = true, modifier = Modifier.weight(1f),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                            )
                            OutlinedTextField(
                                month, { month = it.filter(Char::isDigit).take(2) },
                                label = { Text("月份（可空）") }, singleLine = true, modifier = Modifier.weight(1f),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                            )
                        }
                    }
                    if (vm.isAdmin && !target.isAdmin) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("开荒元老", fontWeight = FontWeight.SemiBold)
                                Text("手动设置，信用上限 10000", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
                            }
                            Switch(checked = founder, onCheckedChange = { founder = it }, colors = SwitchDefaults.colors(checkedTrackColor = AppColors.gold))
                        }
                    }
                    PrimaryButton("保存档案") {
                        if (target.isAdmin) {
                            vm.saveSelfProfile(name, bio, 0, 0)
                        } else {
                            val y = year.toIntOrNull() ?: 0
                            val m = month.toIntOrNull()?.takeIf { it in 1..12 } ?: 0
                            if (y !in 1900..2100) {
                                vm.snack("加入年份不对")
                            } else if (vm.isAdmin) {
                                vm.saveMemberProfile(target, name, bio, y, m, founder)
                            } else {
                                vm.saveSelfProfile(name, bio, y, m)
                            }
                        }
                    }
                }
            }
        } else if (!target.isAdmin && target.joinYear <= 0) {
            item {
                CardBox { Text("对方还没填加入时间。", color = AppColors.muted, style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}

@Composable
private fun RowScope.ProfileStat(label: String, value: String) {
    Surface(color = AppColors.surfaceVariant, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f)) {
        Column(Modifier.padding(9.dp)) {
            Text(label, color = AppColors.muted, style = MaterialTheme.typography.labelSmall)
            Text(value, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall, maxLines = 2)
        }
    }
}

@Composable
fun TeamSettingsScreen(vm: WalletViewModel) {
    val currency by vm.currencyName.collectAsStateWithLifecycle()
    val currentCode by vm.pointsCode.collectAsStateWithLifecycle()
    var currencyInput by remember { mutableStateOf(currency) }
    val teamName by vm.teamName.collectAsStateWithLifecycle()
    val cover by vm.coverImage.collectAsStateWithLifecycle()
    var teamInput by remember { mutableStateOf(teamName) }
    // 外部值变了（同步拉到新名字 / 切换社区），输入框跟着走，不要一直攥着旧草稿
    LaunchedEffect(teamName) { teamInput = teamName }
    LaunchedEffect(currency) { currencyInput = currency }
    var showClear by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val coverPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val encoded = encodeCommunityCover(context, uri)
            if (encoded != null) vm.saveCommunityCover(encoded) else vm.snack("图片读取失败")
        }
    }
    LazyColumn(
        Modifier.fillMaxSize().background(AppColors.bg),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item { PageHeader("社区设置", teamName, onBack = { vm.pop() }) }
        item {
            CardBox {
                Text("社区名称", fontWeight = FontWeight.Bold)
                Text("一个社区只有一种积分，社区名和积分名可以不同。", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(teamInput, { teamInput = it.take(20) }, label = { Text("社区名称") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Button(onClick = { vm.saveCommunityName(teamInput) }, shape = RoundedCornerShape(50)) {
                    Text("保存社区名称")
                }
            }
        }
        item {
            CardBox {
                Text("社区背景图", fontWeight = FontWeight.Bold)
                Text("建议横图。会自动压缩；所有成员同步后看到同一张背景。", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
                CommunityHero(teamName, currency, "管理员", compact = true, coverImage = cover)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { coverPicker.launch("image/*") }, shape = RoundedCornerShape(50)) { Text("选择图片") }
                    OutlinedButton(onClick = { vm.saveCommunityCover("") }, shape = RoundedCornerShape(50)) { Text("移除背景") }
                }
            }
        }
        item {
            CardBox {
                Text("积分名称", fontWeight = FontWeight.Bold)
                Text("每个社区只有一种积分。名字只做显示，不影响零和。", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(currencyInput, { currencyInput = it.take(20) }, label = { Text("例如：工分 / 工时 / 贡献分") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Button(onClick = { vm.savePointsName(currencyInput) }, shape = RoundedCornerShape(50)) {
                    Text("保存积分名称")
                }
                Text("加入码：${currentCode.ifBlank { "生成中" }}", color = AppColors.muted, style = MaterialTheme.typography.labelSmall)
            }
        }
        item {
            CardBox {
                Text("一键清空余额数据", fontWeight = FontWeight.Bold, color = AppColors.danger)
                Text("清空本工会全部流水、工时和余额，所有人回到 0；账号、工作、成员、加入时间保留。", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
                Button(
                    onClick = { showClear = true },
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(containerColor = AppColors.danger)
                ) { Text("清空全部余额") }
            }
        }
        item {
            CardBox {
                Text("同步 / 备份", fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { vm.syncNow() }, shape = RoundedCornerShape(50)) { Text("立即同步") }
                    OutlinedButton(onClick = { vm.backupNow() }, shape = RoundedCornerShape(50)) { Text("加密备份") }
                    OutlinedButton(onClick = { vm.refreshCatalog() }, shape = RoundedCornerShape(50)) { Text("刷目录") }
                }
            }
        }
    }
    if (showClear) {
        AlertDialog(
            onDismissRequest = { showClear = false },
            title = { Text("清空全部余额？") },
            text = { Text("所有成员的余额和流水归零，账号不销。这个操作会广播给全工会，不能撤销。") },
            confirmButton = {
                Button(onClick = { showClear = false; vm.clearAllBalances() }, colors = ButtonDefaults.buttonColors(containerColor = AppColors.danger)) { Text("确定清空") }
            },
            dismissButton = { TextButton(onClick = { showClear = false }) { Text("取消") } }
        )
    }
}

@Composable
fun SettingsScreen(vm: WalletViewModel) {
    val identity by vm.identity.collectAsStateWithLifecycle()
    val pending by vm.pendingOutbox.collectAsStateWithLifecycle()
    val failed by vm.failedCount.collectAsStateWithLifecycle()
    val user = identity ?: return
    var soundOn by remember { mutableStateOf(vm.soundEnabled()) }
    var volume by remember { mutableStateOf(vm.soundVolume()) }
    var vibration by remember { mutableStateOf(vm.vibrationEnabled()) }
    val darkMode by vm.darkMode.collectAsStateWithLifecycle()
    var relay by remember { mutableStateOf(user.relayUrl.ifBlank { com.gongfen.wallet.BuildConfig.RELAY_URL }) }
    var showClear by remember { mutableStateOf(false) }
    val context = LocalContext.current

    LazyColumn(
        Modifier.fillMaxSize().background(AppColors.bg),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 36.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item { PageHeader("设置", "音效、震动、同步、中转、数据", onBack = { vm.pop() }) }
        item {
            CardBox {
                Text("声音与反馈", fontWeight = FontWeight.Bold)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("音效", fontWeight = FontWeight.SemiBold)
                        Text("开工、暂停、成功、转账都会响", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = soundOn, onCheckedChange = {
                        soundOn = it
                        vm.setSoundEnabled(it)
                    }, colors = SwitchDefaults.colors(checkedTrackColor = AppColors.green))
                }
                Text("音量 ${(volume * 100).toInt()}%", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
                Slider(
                    value = volume,
                    onValueChange = {
                        volume = it
                        vm.setSoundVolume(it)
                    },
                    valueRange = 0f..1f
                )
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("暗色主题", fontWeight = FontWeight.SemiBold)
                        Text("切换深色背景，所有页面统一配色", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = darkMode, onCheckedChange = { vm.setDarkMode(it) }, colors = SwitchDefaults.colors(checkedTrackColor = AppColors.green))
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("震动", fontWeight = FontWeight.SemiBold)
                        Text("信用预警时震一下", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = vibration, onCheckedChange = {
                        vibration = it
                        vm.setVibrationEnabled(it)
                    }, colors = SwitchDefaults.colors(checkedTrackColor = AppColors.green))
                }
            }
        }
        item {
            CardBox {
                Text("同步与备份", fontWeight = FontWeight.Bold)
                DeliverySummary(pending, failed)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { vm.syncNow() }, shape = RoundedCornerShape(50)) { Text("立即同步") }
                    OutlinedButton(onClick = { vm.backupNow() }, shape = RoundedCornerShape(50)) { Text("加密备份") }
                    OutlinedButton(onClick = { vm.push(Route(R.SECURITY)) }, shape = RoundedCornerShape(50)) { Text("恢复码") }
                }
            }
        }
        item {
            CardBox {
                Text("社区服务器", fontWeight = FontWeight.Bold)
                OutlinedTextField(relay, { relay = it }, singleLine = true, modifier = Modifier.fillMaxWidth(), label = { Text("服务器完整地址") })
                Text("本地测试请连接服务器所在网络，地址变化后在此更新。", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
                Button(onClick = { vm.updateRelay(relay) }, shape = RoundedCornerShape(50)) { Text("保存地址") }
                OutlinedButton(onClick = { vm.syncNow() }, shape = RoundedCornerShape(50)) { Text("同步并检查连接") }
            }
        }
        if (user.isAdmin) {
            item {
                CardBox {
                    Text("管理员设置", fontWeight = FontWeight.Bold)
                    MenuRow("团队设置", "积分名称、邀请码、清空余额", Icons.Outlined.Tune) { vm.push(Route(R.TEAM_SETTINGS)) }
                }
            }
        }
        item {
            CardBox {
                Text("本机数据", fontWeight = FontWeight.Bold)
                Text("退出会清空本机私钥和账本，账号不会自动注销。", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
                Button(
                    onClick = { showClear = true },
                    colors = ButtonDefaults.buttonColors(containerColor = AppColors.danger),
                    shape = RoundedCornerShape(50)
                ) { Text("退出并清空本机") }
            }
        }
        item {
            Text(
                "工分记 ${com.gongfen.wallet.BuildConfig.VERSION_NAME} · 端到端加密 · ${user.relayUrl.ifBlank { com.gongfen.wallet.BuildConfig.RELAY_URL }}",
                color = AppColors.muted,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp)
            )
        }
    }
    if (showClear) {
        AlertDialog(
            onDismissRequest = { showClear = false },
            title = { Text("清空本机？") },
            text = { Text("私钥和恢复码都会没，除非你抄过恢复码。") },
            confirmButton = {
                Button(onClick = { showClear = false; vm.clearAllLocal {} }, colors = ButtonDefaults.buttonColors(containerColor = AppColors.danger)) { Text("清空") }
            },
            dismissButton = { TextButton(onClick = { showClear = false }) { Text("取消") } }
        )
    }
}

internal fun encodeCommunityCover(
    context: android.content.Context,
    uri: android.net.Uri,
    maxEdge: Int = 1600
): String? = runCatching {
    val source = context.contentResolver.openInputStream(uri)?.use { input ->
        BitmapFactory.decodeStream(input)
    } ?: return null
    try {
        fun compress(edge: Int, quality: Int): ByteArray {
            val scale = minOf(1f, edge.toFloat() / maxOf(source.width, source.height))
            val bitmap = if (scale < 1f) {
                Bitmap.createScaledBitmap(source,
                    (source.width * scale).toInt().coerceAtLeast(1),
                    (source.height * scale).toInt().coerceAtLeast(1), true)
            } else source
            try {
                return ByteArrayOutputStream().use { output ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, quality, output)
                    output.toByteArray()
                }
            } finally {
                if (bitmap !== source) bitmap.recycle()
            }
        }
        var edge = maxEdge
        var bytes = compress(edge, 86)
        // Keep encrypted catalogs, invitations and backups within relay limits.
        while (bytes.size > 220_000 && edge > 640) {
            edge = (edge * 0.8f).toInt().coerceAtLeast(640)
            bytes = compress(edge, 80)
        }
        Base64.encodeToString(bytes, Base64.NO_WRAP)
    } finally {
        source.recycle()
    }
}.getOrNull()


@Composable
fun SecurityScreen(vm: WalletViewModel) {
    val identity by vm.identity.collectAsStateWithLifecycle()
    val pending by vm.pendingOutbox.collectAsStateWithLifecycle()
    val failed by vm.failedCount.collectAsStateWithLifecycle()
    val user = identity ?: return
    var reveal by remember { mutableStateOf(false) }
    val context = LocalContext.current
    LazyColumn(
        Modifier.fillMaxSize().background(AppColors.bg),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 36.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item { PageHeader("安全与恢复", "恢复码、换机、加密备份", onBack = { vm.pop() }) }
        item {
            CardBox {
                Text("恢复码", fontWeight = FontWeight.Bold)
                Text("换手机只认它。截屏或抄下来，别发给别人。", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
                Text(
                    if (reveal) user.recoveryCode else "••••••••••••••••••••••••",
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { reveal = !reveal }) { Text(if (reveal) "隐藏" else "显示") }
                    TextButton(onClick = { copyToClipboard(context, user.recoveryCode) }) { Text("复制") }
                }
            }
        }
        item {
            CardBox {
                Text("换机恢复", fontWeight = FontWeight.Bold)
                Text("云端只有密文，恢复码是唯一钥匙。恢复会覆盖本机账本和成员。", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
                PrimaryButton("恢复账号") { vm.push(Route(R.RESTORE)) }
            }
        }
        item {
            CardBox {
                Text("加密备份", fontWeight = FontWeight.Bold)
                DeliverySummary(pending, failed)
                Button(onClick = { vm.backupNow() }, shape = RoundedCornerShape(50)) { Text("立即上传加密备份") }
            }
        }
        item {
            CardBox {
                Text("身份指纹", fontWeight = FontWeight.Bold)
                Text(user.userId, color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
                Text("加密 ${com.gongfen.wallet.crypto.CryptoBox.fingerprint(user.encPub)}", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
                Text("签名 ${com.gongfen.wallet.crypto.CryptoBox.fingerprint(user.sigPub)}", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
                Text("P-256 · ECDH + HKDF-SHA256 + AES-256-GCM", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
fun RestoreScreen(vm: WalletViewModel) {
    var userId by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var showCode by remember { mutableStateOf(false) }
    val loading by vm.loading.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().background(AppColors.bg).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PageHeader("恢复账号", "输入用户 ID 和恢复码", onBack = { vm.pop() })
        CardBox {
            OutlinedTextField(userId, { userId = it }, label = { Text("用户 ID（GF-...）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(code, { code = it }, label = { Text("恢复码") }, singleLine = true,
                visualTransformation = if (showCode) androidx.compose.ui.text.input.VisualTransformation.None
                    else androidx.compose.ui.text.input.PasswordVisualTransformation(),
                trailingIcon = { TextButton(onClick = { showCode = !showCode }) { Text(if (showCode) "隐藏" else "显示", color = AppColors.greenDeep) } },
                modifier = Modifier.fillMaxWidth())
            PrimaryButton(if (loading) "恢复中..." else "从加密备份恢复", enabled = !loading) {
                vm.restoreAccount(userId, code) { ok, msg ->
                    vm.snack(msg)
                    if (ok) vm.popToRoot()
                }
            }
            Text("云端只有密文，恢复码是唯一钥匙。", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun DeliverySummary(pending: Int, failed: Int) {
    Text(when {
        failed > 0 -> "$failed 条发送失败 · $pending 条待发送"
        pending > 0 -> "$pending 条待发送"
        else -> "没有待发送的消息"
    }, color = when {
        failed > 0 -> AppColors.danger
        pending > 0 -> AppColors.gold
        else -> AppColors.greenDeep
    })
}

@Composable
private fun TransferNotice(vm: WalletViewModel, userId: String, ops: List<LedgerOpEntity>) {
    val failed by vm.failedCount.collectAsStateWithLifecycle()
    val open = remember(ops, userId) {
        ops.filter { it.createdBy == userId && it.kind == "PAY" && it.status in listOf("QUEUED", "DELIVERED") }
    }
    if (failed == 0 && open.isEmpty()) return
    val queued = open.count { it.status == "QUEUED" }
    Surface(onClick = { vm.push(Route(R.LEDGER)) }, color = AppColors.goldSoft,
        modifier = Modifier.padding(horizontal = 20.dp).fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(16.dp)) {
            if (failed > 0) Text("$failed 条消息发送失败", color = AppColors.danger)
            if (open.isNotEmpty()) Text("转账 · $queued 笔待同步，${open.size - queued} 笔待确认", color = AppColors.gold)
            Text("查看账本，核对前请勿重复付款", color = AppColors.gold, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
internal fun MollyClock(vm: WalletViewModel) {
    val timer by vm.timerUi.collectAsStateWithLifecycle()
    if (!timer.running || vm.isAdmin) return
    Surface(color = if (timer.paused) AppColors.goldSoft else AppColors.greenSoft) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clickable { vm.push(Route(R.TIMER)) }.padding(vertical = 8.dp)) {
                Text(timer.jobName, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                Text((if (timer.paused) "已暂停 · " else "计时中 · ") +
                    com.gongfen.wallet.timer.TimeMath.formatDuration(timer.accumulatedMs))
            }
            TextButton(onClick = { if (timer.paused) vm.resumeTimer() else vm.pauseTimer() }) {
                Text(if (timer.paused) "继续" else "暂停", color = AppColors.greenDeep)
            }
        }
    }
}
