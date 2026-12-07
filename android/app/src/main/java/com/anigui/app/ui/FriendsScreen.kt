package com.anigui.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.PersonRemove
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.anigui.app.data.AnimeSearchResult
import com.anigui.app.data.FriendUser
import com.anigui.app.data.RecommendationItem
import com.anigui.app.state.UiState

@Composable
fun FriendsScreen(
    ui: UiState,
    onRefresh: () -> Unit,
    onMarkAllRead: () -> Unit,
    onOpenDetails: (RecommendationItem) -> Unit,
    onAddToList: (RecommendationItem, String) -> Unit,
    onDeleteRecommendation: (Long) -> Unit,
    onSendFriendRequest: (String, () -> Unit) -> Unit,
    onRespondRequest: (Long, Boolean) -> Unit,
    onRemoveFriend: (String) -> Unit
) {
    val s = LocalStrings.current
    val glassOn = LocalLiquidGlassEnabled.current
    var activeTab by remember { mutableIntStateOf(0) } // 0 = Inbox, 1 = Friends
    var addUsername by remember { mutableStateOf("") }
    var confirmRemoveFriend by remember { mutableStateOf<FriendUser?>(null) }

    confirmRemoveFriend?.let { friend ->
        AlertDialog(
            onDismissRequest = { confirmRemoveFriend = null },
            containerColor = if (glassOn) Color(0xF0111624) else AniColors.BgSurface,
            title = { Text(s.removeFriendConfirmTitle, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold) },
            text = { Text("${friend.name}: ${s.removeFriendConfirmBody}", color = AniColors.TextSecondary, fontSize = 13.sp) },
            confirmButton = {
                Button(
                    onClick = {
                        confirmRemoveFriend = null
                        onRemoveFriend(friend.id)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AniColors.DestructiveFill,
                        contentColor = AniColors.ErrorText
                    )
                ) { Text(s.removeFriend) }
            },
            dismissButton = {
                TextButton(onClick = { confirmRemoveFriend = null }) {
                    Text(s.cancel, color = AniColors.TextSecondary)
                }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .screenCanvasBackground()
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.Group, null, tint = AniColors.AccentHover, modifier = Modifier.size(22.dp))
                Text(s.friendsAndInbox, color = AniColors.TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (activeTab == 0 && ui.unreadRecommendationsCount > 0) {
                    OutlinedButton(
                        onClick = onMarkAllRead,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.height(34.dp)
                    ) {
                        Icon(Icons.Rounded.DoneAll, null, tint = AniColors.AccentHover, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(s.markAllRead, color = AniColors.TextPrimary, fontSize = 11.5.sp)
                    }
                }
                IconButton(
                    onClick = onRefresh,
                    enabled = !ui.socialLoading,
                    modifier = Modifier
                        .size(34.dp)
                        .liquidGlassSurface(
                            tier = GlassTier.Chip,
                            shape = CircleShape,
                            solidFill = AniColors.BgElevated,
                            solidBorder = AniColors.BorderSubtle
                        )
                ) {
                    if (ui.socialLoading) {
                        CircularProgressIndicator(color = AniColors.Accent, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                    } else {
                        Icon(Icons.Rounded.Refresh, s.refresh, tint = AniColors.TextPrimary, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        // Segmented 2-Tab Switcher
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlassSurface(
                    tier = GlassTier.Elevated,
                    shape = RoundedCornerShape(AniRadii.Pill),
                    solidFill = AniColors.BgSurface,
                    solidBorder = AniColors.BorderSubtle
                )
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FriendsSubTabChip(
                label = s.inboxTab,
                icon = Icons.Rounded.Inbox,
                badgeCount = ui.unreadRecommendationsCount,
                selected = activeTab == 0,
                onClick = { activeTab = 0 },
                modifier = Modifier.weight(1f)
            )
            FriendsSubTabChip(
                label = s.friendsTab,
                icon = Icons.Rounded.Group,
                badgeCount = ui.pendingFriendRequestsCount,
                selected = activeTab == 1,
                onClick = { activeTab = 1 },
                modifier = Modifier.weight(1f)
            )
        }

        if (activeTab == 0) {
            // INBOX TAB
            if (ui.recommendations.isEmpty() && !ui.socialLoading) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlassSurface(
                            tier = GlassTier.Card,
                            shape = RoundedCornerShape(AniRadii.Card),
                            solidFill = AniColors.BgSurface,
                            solidBorder = AniColors.BorderSubtle
                        )
                        .padding(22.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.Inbox, null, tint = AniColors.TextMuted, modifier = Modifier.size(34.dp))
                        Text(s.emptyInbox, color = AniColors.TextSecondary, fontSize = 13.sp)
                    }
                }
            } else {
                for (rec in ui.recommendations) {
                    RecommendationCard(
                        rec = rec,
                        ui = ui,
                        onOpenDetails = { onOpenDetails(rec) },
                        onAddToList = { listId -> onAddToList(rec, listId) },
                        onDelete = { onDeleteRecommendation(rec.id) }
                    )
                }
            }
        } else {
            // FRIENDS TAB
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlassSurface(
                        tier = GlassTier.Card,
                        shape = RoundedCornerShape(AniRadii.Card),
                        solidFill = AniColors.BgSurface,
                        solidBorder = AniColors.BorderSubtle
                    )
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.PersonAdd, null, tint = AniColors.AccentHover, modifier = Modifier.size(18.dp))
                    Text(s.sendRequest, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = addUsername,
                        onValueChange = { addUsername = it },
                        placeholder = { Text(s.addFriendHint, color = AniColors.TextMuted, fontSize = 12.5.sp) },
                        singleLine = true,
                        colors = aniTextFieldColors(),
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            onSendFriendRequest(addUsername) { addUsername = "" }
                        },
                        enabled = !ui.socialActionBusy && addUsername.trim().isNotEmpty(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AniColors.Accent,
                            contentColor = AniColors.OnAccent
                        ),
                        modifier = Modifier.height(50.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.Send, null, modifier = Modifier.size(16.dp))
                    }
                }
            }

            if (ui.incomingFriendRequests.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlassSurface(
                            tier = GlassTier.Card,
                            shape = RoundedCornerShape(AniRadii.Card),
                            accentBorder = AniColors.Accent.copy(alpha = 0.40f),
                            solidFill = AniColors.BgSurface,
                            solidBorder = AniColors.BorderSubtle
                        )
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(s.pendingRequests, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        StatusPill("${ui.incomingFriendRequests.size}", AniColors.Accent)
                    }
                    for (req in ui.incomingFriendRequests) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .liquidGlassSurface(
                                    tier = GlassTier.Elevated,
                                    shape = RoundedCornerShape(AniRadii.Tile),
                                    solidFill = AniColors.BgElevated,
                                    solidBorder = AniColors.BorderSubtle
                                )
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            AvatarCircle(avatar = req.avatar, name = req.name, isAdmin = false, size = 38.dp)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(req.name, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("@${req.userId}", color = AniColors.TextMuted, fontSize = 11.5.sp)
                            }
                            IconButton(
                                onClick = { onRespondRequest(req.friendshipId, true) },
                                enabled = !ui.socialActionBusy,
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(AniColors.BadgeArabic.copy(alpha = 0.22f))
                            ) {
                                Icon(Icons.Rounded.Check, s.accept, tint = AniColors.BadgeArabic, modifier = Modifier.size(18.dp))
                            }
                            IconButton(
                                onClick = { onRespondRequest(req.friendshipId, false) },
                                enabled = !ui.socialActionBusy,
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(AniColors.DestructiveFill)
                            ) {
                                Icon(Icons.Rounded.Close, s.decline, tint = AniColors.ErrorText, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }

            if (ui.outgoingFriendRequests.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlassSurface(
                            tier = GlassTier.Card,
                            shape = RoundedCornerShape(AniRadii.Card),
                            solidFill = AniColors.BgSurface,
                            solidBorder = AniColors.BorderSubtle
                        )
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(s.outgoingRequests, color = AniColors.TextSecondary, fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                    for (req in ui.outgoingFriendRequests) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            AvatarCircle(avatar = req.avatar, name = req.name, isAdmin = false, size = 32.dp)
                            Text(req.name, color = AniColors.TextPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            StatusPill("@${req.userId}", AniColors.BadgeWarn)
                        }
                    }
                }
            }

            // Accepted Friends
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlassSurface(
                        tier = GlassTier.Card,
                        shape = RoundedCornerShape(AniRadii.Card),
                        solidFill = AniColors.BgSurface,
                        solidBorder = AniColors.BorderSubtle
                    )
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(s.acceptedFriends, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    StatusPill("${ui.friends.size}", AniColors.BadgeArabic)
                }
                if (ui.friends.isEmpty()) {
                    Text(s.noFriendsYet, color = AniColors.TextMuted, fontSize = 12.5.sp)
                } else {
                    for (f in ui.friends) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .liquidGlassSurface(
                                    tier = GlassTier.Elevated,
                                    shape = RoundedCornerShape(AniRadii.Tile),
                                    solidFill = AniColors.BgElevated,
                                    solidBorder = AniColors.BorderSubtle
                                )
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            AvatarCircle(avatar = f.avatar, name = f.name, isAdmin = false, size = 38.dp)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(f.name, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("@${f.id}", color = AniColors.TextMuted, fontSize = 11.5.sp)
                            }
                            IconButton(
                                onClick = { confirmRemoveFriend = f },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(Icons.Rounded.PersonRemove, s.removeFriend, tint = AniColors.ErrorText, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(LocalFloatingNavBottomPadding.current))
    }
}

@Composable
private fun FriendsSubTabChip(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    badgeCount: Int,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(AniRadii.Pill)
    Row(
        modifier = modifier
            .clip(shape)
            .background(if (selected) AniColors.Accent else Color.Transparent)
            .border(
                width = if (selected) 1.dp else 0.dp,
                color = if (selected) AniColors.AccentHover else Color.Transparent,
                shape = shape
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (selected) AniColors.OnAccent else AniColors.TextSecondary,
            modifier = Modifier.size(17.dp)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            label,
            color = if (selected) AniColors.OnAccent else AniColors.TextSecondary,
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
            maxLines = 1
        )
        if (badgeCount > 0) {
            Spacer(Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (selected) AniColors.OnAccent.copy(alpha = 0.22f) else AniColors.Accent)
                    .padding(horizontal = 6.dp, vertical = 1.dp)
            ) {
                Text(
                    badgeCount.toString(),
                    color = if (selected) AniColors.OnAccent else AniColors.OnAccent,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }
        }
    }
}

@Composable
private fun RecommendationCard(
    rec: RecommendationItem,
    ui: UiState,
    onOpenDetails: () -> Unit,
    onAddToList: (String) -> Unit,
    onDelete: () -> Unit
) {
    val s = LocalStrings.current
    var showListMenu by remember(rec.id) { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .liquidGlassSurface(
                tier = GlassTier.Card,
                shape = RoundedCornerShape(AniRadii.Card),
                accentBorder = if (!rec.isRead) AniColors.Accent.copy(alpha = 0.65f) else null,
                solidFill = AniColors.BgSurface,
                solidBorder = if (!rec.isRead) AniColors.Accent else AniColors.BorderSubtle
            )
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                AvatarCircle(avatar = rec.senderAvatar, name = rec.senderName, isAdmin = false, size = 28.dp)
                Text(
                    "${rec.senderName} ${s.sentYou}",
                    color = AniColors.TextSecondary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!rec.isRead) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(AniColors.Accent)
                    )
                }
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Rounded.DeleteOutline, s.delete, tint = AniColors.TextMuted, modifier = Modifier.size(17.dp))
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PosterCard(
                coverUrl = rec.posterUrl,
                title = rec.title,
                compact = true,
                modifier = Modifier.width(68.dp),
                onClick = onOpenDetails
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    rec.title,
                    color = AniColors.TextPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.5.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                StatusPill(rec.mediaType.uppercase(), AniColors.Accent)
                if (rec.note.isNotBlank()) {
                    Text(
                        rec.note,
                        color = AniColors.TextSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onOpenDetails,
                colors = ButtonDefaults.buttonColors(
                    containerColor = AniColors.Accent,
                    contentColor = AniColors.OnAccent
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier.weight(1f).height(36.dp)
            ) {
                Icon(Icons.Rounded.Info, null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(5.dp))
                Text(s.details, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }
            Box(modifier = Modifier.weight(1f)) {
                OutlinedButton(
                    onClick = { showListMenu = true },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier.fillMaxWidth().height(36.dp)
                ) {
                    Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, null, tint = AniColors.TextPrimary, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(s.addToList, color = AniColors.TextPrimary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                DropdownMenu(
                    expanded = showListMenu,
                    onDismissRequest = { showListMenu = false }
                ) {
                    for (sl in ui.library.statusLists) {
                        DropdownMenuItem(
                            text = { Text(sl.name, fontSize = 13.sp) },
                            onClick = {
                                showListMenu = false
                                onAddToList(sl.id)
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ShareRecommendationBottomSheet(
    anime: AnimeSearchResult?,
    friends: List<FriendUser>,
    sending: Boolean,
    onDismiss: () -> Unit,
    onOpenFriends: () -> Unit,
    onSend: (AnimeSearchResult, List<String>, String) -> Unit
) {
    val s = LocalStrings.current
    val glassOn = LocalLiquidGlassEnabled.current
    val theme = LocalAppTheme.current
    var selectedIds by remember(anime?.anilistId) { mutableStateOf<Set<String>>(emptySet()) }
    var note by remember(anime?.anilistId) { mutableStateOf("") }

    Box(modifier = Modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = anime != null,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(150))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = if (glassOn) 0.56f else 0.46f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss
                    )
            )
        }

        AnimatedVisibility(
            visible = anime != null,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(tween(240, easing = FastOutSlowInEasing)) { it } + fadeIn(tween(180)),
            exit = slideOutVertically(tween(190, easing = FastOutSlowInEasing)) { it } + fadeOut(tween(150))
        ) {
            val item = anime ?: return@AnimatedVisibility
            val sheetShape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
            ) {
                if (glassOn) {
                    FrostedChromeBackdrop(
                        shape = sheetShape,
                        modifier = Modifier.matchParentSize()
                    )
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlassSurface(
                            tier = GlassTier.Modal,
                            shape = sheetShape,
                            accentBorder = theme.primaryAccent.copy(alpha = 0.42f),
                            solidFill = AniColors.BgSurface,
                            solidBorder = AniColors.BorderStrong
                        )
                        .navigationBarsPadding()
                        .padding(horizontal = 18.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.AutoMirrored.Rounded.Send, null, tint = AniColors.AccentHover, modifier = Modifier.size(19.dp))
                            Text(s.shareWithFriends, color = AniColors.TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
                        }
                        IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Rounded.Close, s.close, tint = AniColors.TextSecondary, modifier = Modifier.size(18.dp))
                        }
                    }

                    Text(item.title, color = AniColors.AccentHover, fontWeight = FontWeight.Bold, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    HorizontalDivider(color = AniColors.BorderSubtle)

                    if (friends.isEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(s.noAcceptedFriendsToShare, color = AniColors.TextSecondary, fontSize = 13.sp)
                            OutlinedButton(onClick = onOpenFriends, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Rounded.Group, null, tint = AniColors.AccentHover, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(s.friendsAndInbox, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold)
                            }
                        }
                    } else {
                        Text(s.shareSelectFriends, color = AniColors.TextSecondary, fontSize = 12.sp)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 200.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            for (f in friends) {
                                val selected = f.id in selectedIds
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .liquidGlassSurface(
                                            tier = GlassTier.Elevated,
                                            shape = RoundedCornerShape(AniRadii.Tile),
                                            accentBorder = if (selected) AniColors.Accent else null,
                                            solidFill = if (selected) AniColors.AccentSubtle else AniColors.BgElevated,
                                            solidBorder = if (selected) AniColors.Accent else AniColors.BorderSubtle
                                        )
                                        .clickable {
                                            selectedIds = if (selected) selectedIds - f.id else selectedIds + f.id
                                        }
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    AvatarCircle(avatar = f.avatar, name = f.name, isAdmin = false, size = 34.dp)
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(f.name, color = AniColors.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                                        Text("@${f.id}", color = AniColors.TextMuted, fontSize = 11.sp)
                                    }
                                    Box(
                                        modifier = Modifier
                                            .size(22.dp)
                                            .clip(CircleShape)
                                            .background(if (selected) AniColors.Accent else Color.Transparent)
                                            .border(1.5.dp, if (selected) AniColors.Accent else AniColors.BorderStrong, CircleShape),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (selected) {
                                            Icon(Icons.Rounded.Check, null, tint = AniColors.OnAccent, modifier = Modifier.size(14.dp))
                                        }
                                    }
                                }
                            }
                        }

                        OutlinedTextField(
                            value = note,
                            onValueChange = { raw ->
                                note = raw.replace("\r", " ").replace("\n", " ").take(80)
                            },
                            placeholder = { Text(s.shareNoteHint, color = AniColors.TextMuted, fontSize = 12.5.sp) },
                            supportingText = {
                                Text("${note.length}/80", color = AniColors.TextMuted, fontSize = 10.5.sp)
                            },
                            singleLine = true,
                            colors = aniTextFieldColors(),
                            modifier = Modifier.fillMaxWidth()
                        )

                        Button(
                            onClick = { onSend(item, selectedIds.toList(), note) },
                            enabled = !sending && selectedIds.isNotEmpty(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AniColors.Accent,
                                contentColor = AniColors.OnAccent
                            ),
                            modifier = Modifier.fillMaxWidth().height(46.dp)
                        ) {
                            if (sending) {
                                CircularProgressIndicator(color = AniColors.OnAccent, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                            } else {
                                Icon(Icons.AutoMirrored.Rounded.Send, null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("${s.sendRecommendation} (${selectedIds.size})", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }
}
