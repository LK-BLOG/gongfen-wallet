package com.gongfen.wallet.ui

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gongfen.wallet.communityDatabaseName
import com.gongfen.wallet.data.*
import com.gongfen.wallet.ui.theme.AppColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
private fun PersonalAvatar(user: IdentityData, vm: WalletViewModel, editable: Boolean) {
    val context = LocalContext.current
    val prefs = remember(context) {
        context.getSharedPreferences("personal_avatars", android.content.Context.MODE_PRIVATE)
    }
    var avatar by remember(user.userId) { mutableStateOf(prefs.getString(user.userId, "").orEmpty()) }
    val bitmap = profileBitmap(avatar)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val encoded = encodeCommunityCover(context, uri, maxEdge = 512)
            if (encoded == null) vm.snack("图片读取失败")
            else {
                prefs.edit().putString(user.userId, encoded).apply()
                avatar = encoded
            }
        }
    }
    val avatarAction = if (editable) {
        Modifier.clickable(onClickLabel = "设置头像") { picker.launch("image/*") }
    } else Modifier
    Box(
        Modifier.size(if (editable) 76.dp else 56.dp).clip(CircleShape)
            .background(AppColors.greenSoft).then(avatarAction),
        contentAlignment = Alignment.Center
    ) {
        if (bitmap == null) {
            Text(user.name.take(1), color = AppColors.greenDeep, style = MaterialTheme.typography.titleLarge)
        } else {
            Image(bitmap, "头像", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
    }
}

@Composable
internal fun PersonalHeader(user: IdentityData, vm: WalletViewModel) {
    Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = "打开个人档案") {
            vm.push(Route(R.PROFILE, user.userId))
        }.padding(top = 16.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        PersonalAvatar(user, vm, editable = false)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(user.name, style = MaterialTheme.typography.titleLarge)
            Text(user.userId, color = AppColors.muted, style = MaterialTheme.typography.bodySmall,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.Outlined.ChevronRight, null, tint = AppColors.muted)
    }
}

@Composable
internal fun PersonalProfileScreen(user: IdentityData, vm: WalletViewModel) {
    var name by remember(user.userId, user.name) { mutableStateOf(user.name) }
    var bio by remember(user.userId, user.bio) { mutableStateOf(user.bio) }
    Column(
        Modifier.fillMaxSize().background(AppColors.bg).verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        PageHeader("个人档案", onBack = { vm.pop() })
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            PersonalAvatar(user, vm, editable = true)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(user.name, style = MaterialTheme.typography.titleLarge)
                Text(user.userId, color = AppColors.muted, style = MaterialTheme.typography.bodySmall)
            }
        }
        OutlinedTextField(name, { name = it }, label = { Text("名字") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(bio, { bio = it.take(120) }, label = { Text("个人简介") }, maxLines = 3, modifier = Modifier.fillMaxWidth())
        PrimaryButton("保存档案") {
            val member = vm.myMember.value
            vm.saveSelfProfile(name, bio, member?.joinYear ?: user.joinYear, member?.joinMonth ?: user.joinMonth)
        }
    }
}

internal data class CommunitySummary(
    val name: String,
    val cover: String,
    val member: TeamMemberEntity,
    val balance: Long?,
    val currency: String
) {
    val reputation: String get() = if (member.isAdmin) "管理员" else Membership.tier(member).label
}

@Composable
internal fun communitySummary(vm: WalletViewModel, user: IdentityData, membership: CommunityMembership): CommunitySummary {
    val fallback = remember(user.userId, user.name, membership) {
        CommunitySummary(
            membership.teamName, "",
            TeamMemberEntity(user.userId, user.name, isAdmin = membership.isAdmin,
                joinYear = membership.joinYear, joinMonth = membership.joinMonth,
                founder = membership.founder, joinedAt = membership.joinedAt),
            null, membership.pointsName
        )
    }
    if (membership.teamId == user.teamId) {
        val name by vm.teamName.collectAsStateWithLifecycle()
        val cover by vm.coverImage.collectAsStateWithLifecycle()
        val member by vm.myMember.collectAsStateWithLifecycle()
        val balance by vm.myBalance.collectAsStateWithLifecycle()
        val currency by vm.currencyName.collectAsStateWithLifecycle()
        return CommunitySummary(name.ifBlank { fallback.name }, cover, member ?: fallback.member, balance, currency)
    }

    val context = LocalContext.current.applicationContext
    val dbName = communityDatabaseName(membership.teamId, user.memberships.firstOrNull()?.teamId)
    val summary by produceState(fallback, context, membership.teamId, fallback) {
        value = withContext(Dispatchers.IO) {
            val prefs = TeamPrefs(context, membership.teamId)
            val presentation = fallback.copy(
                name = prefs.teamName.ifBlank { fallback.name },
                cover = prefs.coverImage,
                currency = prefs.pointsName.ifBlank { fallback.currency }
            )
            if (!context.getDatabasePath(dbName).exists()) return@withContext presentation
            try {
                val db = WalletDatabase.create(context, dbName)
                try {
                    presentation.copy(
                        member = db.memberDao().byId(user.userId) ?: fallback.member,
                        balance = LedgerMath.balanceFor(db.ledgerOpDao().allAsc(), user.userId)
                    )
                } finally {
                    db.close()
                }
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (_: Exception) {
                presentation
            }
        }
    }
    return summary
}

@Composable
private fun profileBitmap(encoded: String) = remember(encoded) {
    if (encoded.isBlank()) null else runCatching {
        val bytes = Base64.decode(encoded, Base64.DEFAULT)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
    }.getOrNull()
}

@Composable
internal fun CommunityProfileCover(cover: String, height: androidx.compose.ui.unit.Dp = 100.dp) {
    val bitmap = profileBitmap(cover)
    Box(Modifier.fillMaxWidth().height(height).background(Brush.linearGradient(AppColors.heroGradient))) {
        if (bitmap != null) Image(bitmap, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

@Composable
internal fun CommunityProfileScreen(vm: WalletViewModel, teamId: String) {
    val user = vm.identity.collectAsStateWithLifecycle().value ?: return
    val membership = user.memberships.firstOrNull { it.teamId == teamId } ?: return
    val summary = communitySummary(vm, user, membership)
    val joined = if (summary.member.joinYear > 0) Membership.joinText(summary.member)
        else java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM, java.util.Locale.CHINA)
            .format(java.util.Date(summary.member.joinedAt))
    Column(
        Modifier.fillMaxSize().background(AppColors.bg).verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        PageHeader(summary.name, onBack = { vm.pop() })
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = AppColors.card
        ) {
            Column {
                CommunityProfileCover(summary.cover, height = 104.dp)
                Column(Modifier.padding(horizontal = 18.dp, vertical = 16.dp)) {
                    Text("社区积分余额", color = AppColors.muted, style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.height(4.dp))
                    val balance = summary.balance?.let { Amounts.format(it) } ?: "暂无数据"
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(balance, Modifier.alignByBaseline(), style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.SemiBold)
                        if (summary.balance != null) {
                            Text(summary.currency, Modifier.alignByBaseline(), color = AppColors.muted,
                                style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    HorizontalDivider(Modifier.padding(top = 16.dp, bottom = 6.dp), color = AppColors.border.copy(alpha = 0.55f))
                    CommunityDetailRow("声望", summary.reputation, emphasize = true)
                    CommunityDetailRow("加入时间", joined)
                }
            }
        }
    }
}

@Composable
private fun CommunityDetailRow(label: String, value: String, emphasize: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = AppColors.muted, style = MaterialTheme.typography.bodyMedium)
        Text(value, color = if (emphasize) AppColors.gold else AppColors.ink,
            style = MaterialTheme.typography.titleSmall)
    }
}
