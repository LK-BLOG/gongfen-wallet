package com.gongfen.wallet.ui

import com.gongfen.wallet.ui.theme.AppColors

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.painterResource
import com.gongfen.wallet.R as AppR
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import com.gongfen.wallet.data.CrashLogger
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.gongfen.wallet.data.Amounts
import com.gongfen.wallet.data.InviteLinks
import com.gongfen.wallet.data.MemberTier
import com.gongfen.wallet.data.Membership
import com.gongfen.wallet.data.TeamMemberEntity
import com.gongfen.wallet.timer.TimeMath
import com.gongfen.wallet.timer.TimerSnapshot
import com.gongfen.wallet.ui.theme.*
import com.google.zxing.BarcodeFormat
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.roundToLong

@Composable
fun GongfenApp(vm: WalletViewModel = viewModel()) {
    val identity by vm.identity.collectAsStateWithLifecycle()
    val myMember by vm.myMember.collectAsStateWithLifecycle()
    val recovery by vm.recovery.collectAsStateWithLifecycle()
    val creditError by vm.creditError.collectAsStateWithLifecycle()
    val restart by vm.restart.collectAsStateWithLifecycle()
    val darkMode by vm.darkMode.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    var crashText by remember { mutableStateOf(CrashLogger.last(context)) }
    val clipboard = LocalClipboardManager.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    var showProfileSetup by remember { mutableStateOf(false) }
    var promptedFor by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(identity?.userId, myMember?.joinYear, recovery) {
        val user = identity ?: return@LaunchedEffect
        if (recovery == null && !user.isAdmin && user.joinYear <= 0 && (myMember?.joinYear ?: 0) <= 0 && promptedFor != user.userId) {
            promptedFor = user.userId
            showProfileSetup = true
        }
    }

    LaunchedEffect(Unit) {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    LaunchedEffect(Unit) { vm.toast.collect { snackbar.showSnackbar(it) } }
    LaunchedEffect(restart) {
        if (restart) {
            vm.consumeRestart()
            val activity = context as? androidx.activity.ComponentActivity
            activity?.viewModelStore?.clear()
            activity?.recreate()
        }
    }

    GongfenTheme(darkTheme = darkMode) {
    Surface(Modifier.fillMaxSize(), color = AppColors.bg, contentColor = MaterialTheme.colorScheme.onBackground) {
    Box(Modifier.fillMaxSize()) {
        if (identity == null) OnboardingScreen(vm) else MainShell(vm)
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 92.dp))
        recovery?.let { RecoveryDialog(vm, it) }
    }
    creditError?.let { message ->
        AlertDialog(
            onDismissRequest = { vm.clearCreditError() },
            icon = { Icon(Icons.Outlined.Campaign, null, tint = AppColors.danger, modifier = Modifier.size(36.dp)) },
            title = { Text("信用提醒", fontWeight = FontWeight.Bold) },
            text = { Text(message, color = AppColors.inkSoft) },
            confirmButton = { Button(onClick = { vm.clearCreditError() }) { Text("知道了") } }
        )
    }
    if (showProfileSetup && identity != null) {
        ProfileSetupDialog(
            vm = vm,
            onDismiss = { showProfileSetup = false }
        )
    }
    crashText?.let { log ->
        AlertDialog(
            onDismissRequest = {
                CrashLogger.clear(context)
                crashText = null
            },
            title = { Text("上次崩溃日志") },
            text = {
                Box(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                    SelectionContainer {
                        Text(log, fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = AppColors.inkSoft)
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    clipboard.setText(AnnotatedString(log))
                }) { Text("复制日志") }
            },
            dismissButton = {
                TextButton(onClick = {
                    CrashLogger.clear(context)
                    crashText = null
                }) { Text("关闭") }
            }
        )
    }
    }
    }
}

@Composable
private fun ProfileSetupDialog(vm: WalletViewModel, onDismiss: () -> Unit) {
    val identity by vm.identity.collectAsStateWithLifecycle()
    val myMember by vm.myMember.collectAsStateWithLifecycle()
    val user = identity ?: return
    val current = myMember
    var name by remember(user.userId) { mutableStateOf(current?.name ?: user.name) }
    var bio by remember(user.userId) { mutableStateOf(current?.bio ?: user.bio) }
    var year by remember(user.userId) { mutableStateOf((current?.joinYear ?: user.joinYear).takeIf { it > 0 }?.toString() ?: "") }
    var month by remember(user.userId) { mutableStateOf((current?.joinMonth ?: user.joinMonth).takeIf { it in 1..12 }?.toString() ?: "") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("完善个人档案", fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("你还没填加入时间。声望和信用额度按加入时间算，尽快补上。", color = AppColors.danger, style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(name, { name = it }, label = { Text("名字") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(bio, { bio = it.take(120) }, label = { Text("个人简介（可空）") }, modifier = Modifier.fillMaxWidth(), maxLines = 3)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        year, { year = it.filter(Char::isDigit).take(4) },
                        label = { Text("加入年份") }, singleLine = true,
                        modifier = Modifier.weight(1f),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Number)
                    )
                    OutlinedTextField(
                        month, { month = it.filter(Char::isDigit).take(2) },
                        label = { Text("月份（可空）") }, singleLine = true,
                        modifier = Modifier.weight(1f),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Number)
                    )
                }
                Text("加入满一年自动升 VIP，信用 2000；开荒元老由管理员手动设置，信用 10000。", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val y = year.toIntOrNull() ?: 0
                    if (y !in 1900..2100) {
                        vm.snack("加入年份不对")
                        return@Button
                    }
                    vm.saveSelfProfile(name, bio, y, month.toIntOrNull()?.takeIf { it in 1..12 } ?: 0)
                    onDismiss()
                }
            ) { Text("保存档案") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("稍后，首页会继续提醒") } }
    )
}

@Composable
private fun RecoveryDialog(vm: WalletViewModel, code: String) {
    val clipboard = LocalClipboardManager.current
    AlertDialog(
        onDismissRequest = { vm.dismissRecovery() },
        title = { Text("保存恢复码", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("换手机只认它。截屏或抄下来，别发人。", color = AppColors.muted)
                Surface(color = AppColors.greenSoft, shape = RoundedCornerShape(12.dp)) {
                    Text(
                        code,
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp,
                        textAlign = TextAlign.Center
                    )
                }
                TextButton(onClick = { clipboard.setText(AnnotatedString(code)) }) { Text("复制恢复码") }
            }
        },
        confirmButton = {
            Button(onClick = {
                clipboard.setText(AnnotatedString(code))
                vm.dismissRecovery()
            }) { Text("我抄好了") }
        },
        dismissButton = { TextButton(onClick = { vm.dismissRecovery() }) { Text("稍后") } }
    )
}

// ---------------- 主壳 / 自绘侧滑 ----------------

@Composable
private fun MainShell(vm: WalletViewModel) {
    val stack by vm.stack.collectAsStateWithLifecycle()
    val current = stack.lastOrNull() ?: Route(R.HOME)
    val previous = stack.getOrNull(stack.size - 2)
    val tabs = listOf(R.HOME, R.JOBS, R.WORKFLOW, R.LEDGER, R.ME)
    val showTabs = stack.size == 1 && current.r in tabs

    val fullBleedHome = current.r == R.HOME && !vm.isAdmin
    val activity = LocalContext.current as? android.app.Activity
    val useDarkStatusIcons = !fullBleedHome && !com.gongfen.wallet.ui.theme.isDark
    androidx.compose.runtime.SideEffect {
        activity?.window?.let { window ->
            androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
                .isAppearanceLightStatusBars = useDarkStatusIcons
        }
    }

    Scaffold(
        containerColor = AppColors.bg,
        bottomBar = { if (showTabs) Column { MollyClock(vm); BottomBar(vm, current.r) } }
    ) { padding ->
        val direction = androidx.compose.ui.platform.LocalLayoutDirection.current
        Box(Modifier.fillMaxSize().padding(
            start = padding.calculateStartPadding(direction),
            top = if (fullBleedHome) 0.dp else padding.calculateTopPadding(),
            end = padding.calculateEndPadding(direction),
            bottom = padding.calculateBottomPadding()
        )) {
            SwipeBackHost(
                enabled = stack.size > 1,
                onBack = { vm.pop() },
                underlay = previous?.let { route -> { RouteContent(vm, route, preview = true) } }
            ) {
                AnimatedContent(
                    targetState = current,
                    transitionSpec = {
                        (fadeIn(tween(180)) + slideInHorizontally(tween(220)) { it / 16 })
                            .togetherWith(fadeOut(tween(150)))
                    },
                    label = "route"
                ) { route -> RouteContent(vm, route, preview = false) }
            }
        }
    }
}

@Composable
private fun SwipeBackHost(
    enabled: Boolean,
    onBack: () -> Unit,
    underlay: (@Composable () -> Unit)?,
    content: @Composable () -> Unit
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = constraints.maxWidth.toFloat()
        val density = LocalDensity.current
        val edgePx = with(density) { 24.dp.toPx() }
        val offset = remember { Animatable(0f) }
        val scope = rememberCoroutineScope()
        var dragging by remember { mutableStateOf(false) }
        var fromLeft by remember { mutableStateOf(true) }

        if (underlay != null) {
            val progress = (abs(offset.value) / width).coerceIn(0f, 1f)
            Box(
                Modifier.fillMaxSize().graphicsLayer {
                    scaleX = 0.96f + 0.04f * progress
                    scaleY = 0.96f + 0.04f * progress
                    alpha = 0.55f + 0.45f * progress
                }
            ) { underlay() }
        }

        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { translationX = offset.value }
                .pointerInput(enabled, width) {
                    if (!enabled) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragStart = { start ->
                            dragging = start.x <= edgePx || start.x >= size.width - edgePx
                            fromLeft = start.x < size.width / 2f
                        },
                        onHorizontalDrag = { change, amount ->
                            if (dragging) {
                                change.consume()
                                val target = if (fromLeft) {
                                    (offset.value + amount).coerceIn(0f, width)
                                } else {
                                    (offset.value + amount).coerceIn(-width, 0f)
                                }
                                scope.launch { offset.snapTo(target) }
                            }
                        },
                        onDragEnd = {
                            if (dragging) {
                                val progress = abs(offset.value) / width
                                if (progress > 0.30f) {
                                    val destination = if (fromLeft) width else -width
                                    scope.launch {
                                        offset.animateTo(destination, tween(200, easing = FastOutSlowInEasing))
                                        onBack()
                                        offset.snapTo(0f)
                                    }
                                } else {
                                    scope.launch { offset.animateTo(0f, spring(dampingRatio = 0.82f, stiffness = 420f)) }
                                }
                            }
                            dragging = false
                        },
                        onDragCancel = {
                            dragging = false
                            scope.launch { offset.animateTo(0f, spring(dampingRatio = 0.82f, stiffness = 420f)) }
                        }
                    )
                }
        ) { content() }

        Box(Modifier.align(Alignment.CenterStart).fillMaxHeight().width(24.dp).systemGestureExclusion())
        Box(Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(24.dp).systemGestureExclusion())
    }
}

@Composable
private fun BottomBar(vm: WalletViewModel, current: R) {
    val items = listOf(
        Triple(R.HOME, "首页", Icons.Outlined.Home),
        Triple(R.JOBS, "工作", Icons.Outlined.Work),
        Triple(R.WORKFLOW, "任务", Icons.Outlined.Assignment),
        Triple(R.LEDGER, "账本", Icons.Outlined.ReceiptLong),
        Triple(R.ME, "我的", Icons.Outlined.Person)
    )
    Surface(shadowElevation = 12.dp, color = AppColors.card) {
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().heightIn(min = 64.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.forEach { (route, label, icon) ->
                val selected = current == route
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                        .background(if (selected) AppColors.greenSoft else Color.Transparent)
                        .clickable { vm.selectTab(Route(route)) }
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(icon, label, tint = if (selected) AppColors.greenDeep else AppColors.muted, modifier = Modifier.size(24.dp))
                    Text(
                        label,
                        color = if (selected) AppColors.greenDeep else AppColors.muted,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                    )
                }
            }
        }
    }
}

@Composable
private fun RouteContent(vm: WalletViewModel, route: Route, preview: Boolean) {
    when (route.r) {
        R.HOME -> if (vm.isAdmin) AdminHomeScreen(vm) else HomeScreen(vm)
        R.JOBS -> JobsScreen(vm)
        R.WORKFLOW -> WorkflowScreen(vm)
        R.WORKLOG -> WorkLogScreen(vm)
        R.BALANCE_STATS -> BalanceStatsScreen(vm)
        R.COMMUNITIES -> CommunitiesScreen(vm)
        R.ME -> MeScreen(vm)
        R.COMMUNITY_PROFILE -> CommunityProfileScreen(vm, route.arg)
        R.TIMER -> TimerFullScreen(vm)
        R.RECEIVE -> ReceiveScreen(vm)
        R.SCAN -> if (preview) Box(Modifier.fillMaxSize().background(Color.Black)) else ScanScreen(vm)
        R.TRANSFER -> TransferScreen(vm, route.arg)
        R.SUCCESS -> SuccessScreen(vm)
        R.LEDGER -> LedgerScreen(vm)
        R.MEMBERS -> MembersScreen(vm)
        R.PROFILE -> ProfileScreen(vm, route.arg)
        R.TEAM_SETTINGS -> TeamSettingsScreen(vm)
        R.SECURITY -> SecurityScreen(vm)
        R.RESTORE -> RestoreScreen(vm)
        R.SETTINGS -> SettingsScreen(vm)
    }
}

// ---------------- 引导 ----------------

@Composable
private fun OnboardingScreen(vm: WalletViewModel) {
    var mode by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var teamName by remember { mutableStateOf("山居工会") }
    var pointsName by remember { mutableStateOf("工分") }
    var code by remember { mutableStateOf("") }
    var restoreMode by remember { mutableStateOf(false) }
    var restoreId by remember { mutableStateOf("") }
    var restoreCode by remember { mutableStateOf("") }
    var showJoinScan by remember { mutableStateOf(false) }
    val loading by vm.loading.collectAsStateWithLifecycle()

    Box(Modifier.fillMaxSize().background(AppColors.bg)) {
        Column(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
                .verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(64.dp).clip(RoundedCornerShape(20.dp)).background(AppColors.card), contentAlignment = Alignment.Center) {
                    Image(painterResource(AppR.drawable.app_icon_gongfen), contentDescription = "工分记", modifier = Modifier.size(64.dp))
                }
                Spacer(Modifier.width(14.dp))
                Column {
                    Text("工分记", style = MaterialTheme.typography.headlineMedium)
                    Text("山居工会", color = AppColors.muted)
                }
            }
            Text("全工会账目永远零和：有人正数，就有人负数。", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)

            if (!restoreMode) {
                CardBox {
                    Text("你的身份", fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        RoleCard("管理员", "建工会、管人、管活", "ADMIN", mode, Modifier.weight(1f)) { mode = it }
                        RoleCard("员工", "干活挣工分", "WORKER", mode, Modifier.weight(1f)) { mode = it }
                    }
                }
                if (mode.isNotBlank()) {
                    OutlinedTextField(name, { name = it }, label = { Text("我叫什么") }, singleLine = true, modifier = Modifier.fillMaxWidth(), leadingIcon = { Icon(Icons.Outlined.Badge, null) })
                    Text("先注册，加入年份和个人档案登录后再补。没填会一直提醒你。", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
                    if (mode == "ADMIN") {
                        OutlinedTextField(teamName, { teamName = it }, label = { Text("工会名字") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(pointsName, { pointsName = it.take(20) }, label = { Text("积分名称") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Text("每个社区一套积分，名称可以随时在设置里改。", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
                        Text("新管理员默认是「刚来」，信用 0。建好后到「我的 → 成员管理」把自己设为开荒元老，才有 10000 信用发任务。", color = AppColors.danger, style = MaterialTheme.typography.bodySmall)
                        PrimaryButton(if (loading) "创建中..." else "创建社区", enabled = !loading) {
                            vm.createAdmin(name, teamName, pointsName)
                        }
                    } else {
                        OutlinedTextField(
                            code,
                            { code = com.gongfen.wallet.data.PointsRules.normalizeCode(it).take(8) },
                            label = { Text("8 位加入码") },
                            placeholder = { Text("问社区管理员要") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text("输入正确后默认加入该社区。", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
                        PrimaryButton(if (loading) "加入中..." else "加入社区", enabled = !loading) {
                            vm.joinWithCode(name, code)
                        }
                        GhostButton("扫社区二维码") {
                            if (name.isBlank()) vm.snack("先填名字") else showJoinScan = true
                        }
                    }
                }
                TextButton(onClick = { restoreMode = true }) { Text("换手机了？用恢复码找回") }
            } else {
                CardBox {
                    Text("恢复账号", fontWeight = FontWeight.Bold)
                    Text("输入用户 ID 和恢复码，云端只有密文。", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(restoreId, { restoreId = it }, label = { Text("用户 ID") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(restoreCode, { restoreCode = it }, label = { Text("恢复码") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    PrimaryButton(if (loading) "恢复中..." else "恢复", enabled = !loading) {
                        vm.restoreAccount(restoreId, restoreCode) { ok, msg -> if (!ok) vm.snack(msg) }
                    }
                    TextButton(onClick = { restoreMode = false }) { Text("返回") }
                }
            }
            Text(
                "工分与人民币等值，但只在本工会内流通，不能兑换人民币。",
                color = AppColors.muted,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center
            )
        }
        if (showJoinScan) {
            QrScannerPanel(
                title = "扫管理员加入码",
                onClose = { showJoinScan = false },
                onResult = { text ->
                    showJoinScan = false
                    vm.joinWithScanned(name, text)
                }
            )
        }
    }
}

@Composable
private fun RoleCard(title: String, subtitle: String, value: String, selected: String, modifier: Modifier, onClick: (String) -> Unit) {
    val active = selected == value
    Column(
        modifier.clip(RoundedCornerShape(16.dp))
            .background(if (active) AppColors.greenSoft else AppColors.surfaceVariant)
            .border(1.5.dp, if (active) AppColors.green else Color.Transparent, RoundedCornerShape(16.dp))
            .clickable { onClick(value) }
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(title, fontWeight = FontWeight.Bold, color = if (active) AppColors.greenDeep else AppColors.ink)
        Text(subtitle, color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
    }
}

// ---------------- 通用组件 ----------------

@Composable
fun PageHeader(title: String, subtitle: String? = null, onBack: (() -> Unit)? = null, action: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) {
            IconButton(onClick = onBack) { Icon(Icons.Outlined.ArrowBack, "返回") }
            Spacer(Modifier.width(2.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            subtitle?.let { Text(it, color = AppColors.muted, style = MaterialTheme.typography.bodySmall) }
        }
        action?.invoke()
    }
}

@Composable
fun CardBox(
    modifier: Modifier = Modifier,
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(24.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(color = AppColors.card, shape = shape, modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
fun PrimaryButton(text: String, enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.fillMaxWidth().height(52.dp),
        shape = RoundedCornerShape(50),
        colors = ButtonDefaults.buttonColors(containerColor = AppColors.green, contentColor = MaterialTheme.colorScheme.onPrimary)
    ) { Text(text, fontWeight = FontWeight.Bold) }
}

@Composable
fun GhostButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.height(48.dp),
        shape = RoundedCornerShape(50),
        border = androidx.compose.foundation.BorderStroke(1.dp, AppColors.border)
    ) { Text(text, color = AppColors.inkSoft) }
}

@Composable
fun EmptyView(title: String, subtitle: String = "") {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 36.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("(´。＿。｀)", fontSize = 28.sp, color = AppColors.muted)
        Text(title, color = AppColors.inkSoft, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        if (subtitle.isNotBlank()) Text(subtitle, color = AppColors.muted, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
    }
}

fun makeQrBitmap(text: String, size: Int = 720): Bitmap {
    val hints = mapOf(
        EncodeHintType.MARGIN to 2,
        EncodeHintType.CHARACTER_SET to "UTF-8",
        EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M
    )
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints)
    val pixels = IntArray(size * size)
    for (y in 0 until size) for (x in 0 until size) {
        pixels[y * size + x] = if (matrix.get(x, y)) 0xFF111111.toInt() else 0xFFFFFFFF.toInt()
    }
    return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
}

@Composable
fun QrCard(text: String, size: Int = 250) {
    val bitmap = remember(text) { runCatching { makeQrBitmap(text) }.getOrNull() }
    Surface(color = Color.White, shape = RoundedCornerShape(24.dp), modifier = Modifier.size((size + 32).dp)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (bitmap != null) Image(bitmap.asImageBitmap(), "二维码", modifier = Modifier.size(size.dp))
            else Text("二维码生成失败", color = AppColors.muted)
        }
    }
}

fun copyToClipboard(context: Context, text: String) {
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    manager.setPrimaryClip(ClipData.newPlainText("工分记", text))
}

// ---------------- 扫码 ----------------

@Composable
private fun ScanScreen(vm: WalletViewModel) {
    QrScannerPanel(
        title = "扫收款码",
        onClose = { vm.pop() },
        onResult = { text ->
            val join = InviteLinks.codeOf(text)
            if (join != null) vm.snack("这是加入码，请到“我的”里换新号加入")
            else vm.handleScan(text) { member -> vm.push(Route(R.TRANSFER, member.userId)) }
        }
    )
}

@Composable
private fun QrScannerPanel(title: String, onClose: () -> Unit, onResult: (String) -> Unit) {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) { if (!granted) permission.launch(Manifest.permission.CAMERA) }

    val scanned = remember { AtomicBoolean(false) }
    var error by remember { mutableStateOf("") }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var bound by remember { mutableStateOf(false) }
    val scanLine = rememberInfiniteTransition(label = "scan")
    val lineY by scanLine.animateFloat(
        0f, 1f,
        infiniteRepeatable(tween(1600, easing = FastOutSlowInEasing), RepeatMode.Restart),
        label = "line"
    )
    val executor = remember { Executors.newSingleThreadExecutor() }
    val reader = remember {
        MultiFormatReader().apply {
            setHints(mapOf(DecodeHintType.TRY_HARDER to true, DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE)))
        }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val text = decodeBitmapUri(context, uri, reader)
            if (text != null && scanned.compareAndSet(false, true)) onResult(text)
            else error = "这张图没认出二维码，换张清晰的"
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (granted) {
            AndroidView(
                factory = { ctx ->
                    PreviewView(ctx).apply {
                        scaleType = PreviewView.ScaleType.FILL_CENTER
                        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                    }
                },
                modifier = Modifier.fillMaxSize(),
                update = { previewView ->
                    if (bound) return@AndroidView
                    bound = true
                    val future = ProcessCameraProvider.getInstance(context)
                    future.addListener({
                        val provider = future.get()
                        val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
                        val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
                        analysis.setAnalyzer(executor) { image ->
                            try {
                                if (!scanned.get()) {
                                    val text = decodeImage(image, reader)
                                    if (text != null) {
                                        scanned.set(true)
                                        ContextCompat.getMainExecutor(context).execute { onResult(text) }
                                        return@setAnalyzer
                                    }
                                }
                            } finally {
                                runCatching { image.close() }
                            }
                        }
                        runCatching {
                            provider.unbindAll()
                            camera = provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                        }.onFailure { error = "相机启动失败：${it.message?.take(40)}" }
                    }, ContextCompat.getMainExecutor(context))
                }
            )
        } else {
            Column(
                Modifier.fillMaxSize().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(Icons.Outlined.CameraAlt, null, Modifier.size(56.dp), tint = Color.White.copy(alpha = 0.8f))
                Spacer(Modifier.height(12.dp))
                Text("相机权限没给，可以先用相册里的二维码", color = Color.White.copy(alpha = 0.85f))
                Spacer(Modifier.height(16.dp))
                PrimaryButton("给相机权限") { permission.launch(Manifest.permission.CAMERA) }
                TextButton(onClick = { gallery.launch("image/*") }) { Text("从相册选", color = Color.White) }
                TextButton(onClick = onClose) { Text("返回", color = Color.White.copy(alpha = 0.8f)) }
            }
        }

        Box(Modifier.align(Alignment.Center).size(250.dp).border(2.dp, Color.White.copy(alpha = 0.85f), RoundedCornerShape(24.dp))) {
            Canvas(Modifier.fillMaxSize()) {
                val y = size.height * lineY
                drawLine(
                    brush = Brush.horizontalGradient(listOf(Color.Transparent, Green, Color.Transparent)),
                    start = Offset(12.dp.toPx(), y),
                    end = Offset(size.width - 12.dp.toPx(), y),
                    strokeWidth = 3.dp.toPx()
                )
            }
        }
        Row(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(top = 18.dp, start = 16.dp, end = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, "返回", tint = Color.White) }
            Text(title, color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            IconButton(onClick = {
                val torch = camera?.cameraInfo?.torchState?.value == 1
                camera?.cameraControl?.enableTorch(!torch)
            }) { Icon(Icons.Outlined.FlashlightOn, "手电筒", tint = Color.White) }
        }
        Column(Modifier.align(Alignment.BottomCenter).padding(bottom = 34.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                if (error.isNotBlank()) error else "把二维码放框里，或从相册选",
                color = if (error.isNotBlank()) Color(0xFFFFB4B4) else Color.White.copy(alpha = 0.8f),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 24.dp)
            )
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = { error = ""; gallery.launch("image/*") },
                shape = RoundedCornerShape(50),
                border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.4f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
            ) { Text("相册里的码") }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            executor.shutdown()
            runCatching { ProcessCameraProvider.getInstance(context).get().unbindAll() }
        }
    }
}

private fun decodeImage(image: ImageProxy, reader: MultiFormatReader): String? {
    val plane = image.planes.firstOrNull() ?: return null
    val width = image.width
    val height = image.height
    if (width <= 0 || height <= 0) return null
    val gray = QrCodec.grayFromYPlane(plane.buffer, width, height, plane.rowStride, plane.pixelStride)
    return QrCodec.decodeAllRotations(gray, width, height, image.imageInfo.rotationDegrees, reader)
}

private fun decodeBitmapUri(context: Context, uri: Uri, reader: MultiFormatReader): String? = runCatching {
    val bitmap = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } ?: return null
    val max = maxOf(bitmap.width, bitmap.height)
    val scaled = if (max > 1600) {
        val ratio = 1600f / max
        Bitmap.createScaledBitmap(bitmap, (bitmap.width * ratio).toInt(), (bitmap.height * ratio).toInt(), true)
    } else bitmap
    val pixels = IntArray(scaled.width * scaled.height)
    scaled.getPixels(pixels, 0, scaled.width, 0, 0, scaled.width, scaled.height)
    QrCodec.decodePixels(pixels, scaled.width, scaled.height, reader)
}.getOrNull().also { reader.reset() }

// ---------------- 计时 ----------------

@Composable
private fun TimerFullScreen(vm: WalletViewModel) {
    val timer by vm.timerUi.collectAsStateWithLifecycle()
    val members by vm.members.collectAsStateWithLifecycle()
    val currency by vm.currencyName.collectAsStateWithLifecycle()
    var showStop by remember { mutableStateOf(false) }
    val pulse = rememberInfiniteTransition(label = "pulse")
    val pulseScale by pulse.animateFloat(
        1f, 1.025f,
        infiniteRepeatable(tween(1400, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "pulse"
    )
    val targetMs = 8L * 60 * 60 * 1000
    val progress = (timer.accumulatedMs.toFloat() / targetMs).coerceIn(0f, 1f)
    val payers = timer.payerIds.mapNotNull { id -> members.firstOrNull { it.userId == id } }

    val ringTrack = AppColors.ringTrack
    val green = AppColors.green
    Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(AppColors.mintWash, AppColors.bg, AppColors.bg))).padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { vm.pop() }) { Icon(Icons.Outlined.ArrowBack, "返回") }
            Column(Modifier.weight(1f)) {
                Text("${timer.emoji} ${timer.jobName}", style = MaterialTheme.typography.titleLarge)
                Text(
                    "每天(8H) ${Amounts.format(perDayMilli(timer.rateMilli, timer.rateMinutes))} $currency · ${payers.size} 个老板平分",
                    color = AppColors.muted,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Surface(color = if (timer.paused) AppColors.goldSoft else AppColors.greenSoft, shape = RoundedCornerShape(50)) {
                Text(
                    if (timer.paused) "已暂停" else "计时中",
                    color = if (timer.paused) AppColors.gold else AppColors.greenDeep,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        Spacer(Modifier.weight(0.7f))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Box(Modifier.size(286.dp).graphicsLayer { scaleX = pulseScale; scaleY = pulseScale }) {
                Canvas(Modifier.fillMaxSize()) {
                    val stroke = 16.dp.toPx()
                    drawArc(
                        color = ringTrack, startAngle = 135f, sweepAngle = 270f, useCenter = false,
                        style = Stroke(stroke, cap = StrokeCap.Round),
                        size = Size(size.width - stroke, size.height - stroke),
                        topLeft = Offset(stroke / 2, stroke / 2)
                    )
                    drawArc(
                        brush = Brush.sweepGradient(listOf(green, green, green)),
                        startAngle = 135f, sweepAngle = 270f * progress, useCenter = false,
                        style = Stroke(stroke, cap = StrokeCap.Round),
                        size = Size(size.width - stroke, size.height - stroke),
                        topLeft = Offset(stroke / 2, stroke / 2)
                    )
                }
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Text(TimeMath.formatDuration(timer.accumulatedMs), fontSize = 42.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                    Text("目标 8 小时 · ${(progress * 100).roundToLong()}%", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Text("工资 ${Amounts.format(timer.pointsMilli)} $currency", color = AppColors.greenDeep, fontSize = 30.sp, fontWeight = FontWeight.Bold)
        Text("结算后你的余额增加 ${Amounts.format(timer.pointsMilli)}", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
        Text("由 ${payers.joinToString("、") { it.name }} 共同支付", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.weight(1f))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(
                onClick = { if (timer.paused) vm.resumeTimer() else vm.pauseTimer() },
                modifier = Modifier.weight(1.4f).height(58.dp),
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(containerColor = if (timer.paused) AppColors.green else AppColors.ink,
                    contentColor = if (timer.paused) MaterialTheme.colorScheme.onPrimary else AppColors.bg)
            ) {
                Icon(if (timer.paused) Icons.Filled.PlayArrow else Icons.Filled.Pause, null)
                Spacer(Modifier.width(6.dp))
                Text(if (timer.paused) "继续" else "暂停", fontWeight = FontWeight.Bold)
            }
            OutlinedButton(
                onClick = { showStop = true },
                modifier = Modifier.weight(1f).height(58.dp),
                shape = RoundedCornerShape(50),
                border = androidx.compose.foundation.BorderStroke(1.dp, AppColors.border),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = AppColors.danger)
            ) { Text("结算", fontWeight = FontWeight.Bold) }
        }
        Spacer(Modifier.height(10.dp))
    }

    if (showStop) {
        AlertDialog(
            onDismissRequest = { showStop = false },
            title = { Text("结束并结算？") },
            text = {
                Text("本次 ${TimeMath.formatDuration(timer.accumulatedMs)}，工资 ${Amounts.format(timer.pointsMilli)} $currency，由 ${payers.size} 个老板平摊。如果暂时付不了，工时会存到“工作 → 待结算”，你可以继续开工。")
            },
            confirmButton = { Button(onClick = { showStop = false; vm.stopTimer() }) { Text("结束并结算") } },
            dismissButton = { TextButton(onClick = { showStop = false }) { Text("再干会儿") } }
        )
    }
}
