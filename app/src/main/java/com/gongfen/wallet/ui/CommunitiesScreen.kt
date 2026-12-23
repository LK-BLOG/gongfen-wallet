package com.gongfen.wallet.ui

import com.gongfen.wallet.ui.theme.AppColors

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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import com.gongfen.wallet.data.PointsRules
import com.gongfen.wallet.data.TeamPrefs

@Composable
fun CommunitiesScreen(vm: WalletViewModel) {
    val identity by vm.identity.collectAsStateWithLifecycle()
    val user = identity ?: return
    val context = LocalContext.current
    var showJoin by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    LazyColumn(
        Modifier.fillMaxSize().background(AppColors.bg),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 36.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { PageHeader("我的社区", "同一个身份，加入多个社区", onBack = { vm.pop() }) }
        items(user.memberships, key = { it.teamId }) { m ->
            val active = m.teamId == user.teamId
            val cover = remember(m.teamId) { TeamPrefs(context, m.teamId).coverImage }
            val bitmap = remember(cover) {
                if (cover.isBlank()) null else runCatching {
                    val bytes = Base64.decode(cover, Base64.DEFAULT)
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                }.getOrNull()
            }
            Surface(
                color = AppColors.card,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.fillMaxWidth().clickable {
                    if (!active) vm.switchCommunity(m.teamId)
                }
            ) {
                Column {
                    Box(
                        Modifier.fillMaxWidth().height(104.dp).background(
                            Brush.linearGradient(communityColors(m.teamId))
                        )
                    ) {
                        if (bitmap != null) {
                            Image(bitmap, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            Box(
                                Modifier.fillMaxSize().background(
                                    Brush.verticalGradient(
                                        listOf(Color.Black.copy(alpha = 0.12f), Color.Black.copy(alpha = 0.52f))
                                    )
                                )
                            )
                        }
                        Row(
                            Modifier.fillMaxSize().padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(Modifier.size(46.dp).background(Color.White.copy(alpha = 0.25f), CircleShape), contentAlignment = Alignment.Center) {
                                Text(m.teamName.take(1), color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(m.teamName, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                                Text("${m.pointsName} · ${if (m.isAdmin) "管理员" else "成员"}", color = Color.White.copy(alpha = 0.86f), style = MaterialTheme.typography.bodySmall)
                            }
                            if (active) Icon(Icons.Outlined.Check, null, tint = Color.White)
                        }
                    }
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (active) "当前社区" else "点击切换", color = if (active) AppColors.greenDeep else AppColors.muted, style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.weight(1f))
                        if (!active) Icon(Icons.Outlined.ChevronRight, null, tint = AppColors.muted)
                    }
                }
            }
        }
        item {
            Button(
                onClick = { showJoin = true },
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(containerColor = AppColors.green),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Outlined.Add, null)
                Spacer(Modifier.width(6.dp))
                Text("加入新社区")
            }
        }
        item {
            Text("切换社区会重新加载当前社区的账本、成员和任务；其他社区数据不会串。", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
        }
    }
    if (showJoin) {
        AlertDialog(
            onDismissRequest = { showJoin = false },
            title = { Text("加入新社区") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        code,
                        { code = PointsRules.normalizeCode(it).take(8) },
                        label = { Text("8 位加入码") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("加入后会自动切到新社区。", color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                Button(onClick = {
                    vm.joinCommunity(code)
                    showJoin = false
                }) { Text("加入") }
            },
            dismissButton = { TextButton(onClick = { showJoin = false }) { Text("取消") } }
        )
    }
}

private fun communityColors(seed: String): List<Color> {
    val palettes = listOf(
        listOf(Color(0xFF8B5E3C), Color(0xFF6B4226)),
        listOf(Color(0xFFA46739), Color(0xFF6C3921)),
        listOf(Color(0xFF89513B), Color(0xFF5A352A)),
        listOf(Color(0xFF91633F), Color(0xFF593A22)),
        listOf(Color(0xFF855B42), Color(0xFF483021))
    )
    return palettes[Math.floorMod(seed.hashCode(), palettes.size)]
}
