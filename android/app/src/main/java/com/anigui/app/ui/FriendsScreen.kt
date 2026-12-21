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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.PersonRemove
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Star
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.anigui.app.data.AnimeSearchResult
import com.anigui.app.data.FriendUser
import com.anigui.app.data.MAX_WATCH_PARTY_INVITE_RECEIVERS
import com.anigui.app.data.MediaFilter
import com.anigui.app.data.MediaKind
import com.anigui.app.data.RecommendationItem
import com.anigui.app.data.WatchInviteItem
import com.anigui.app.data.WatchStatsCalculator
import com.anigui.app.data.resolveMediaKindForFilter
import com.anigui.app.state.UiState
import com.anigui.app.state.WatchPartyLaunchTarget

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
    onRemoveFriend: (String) -> Unit,
    onJoinWatchInvite: (WatchInviteItem) -> Unit = {},
    onDismissWatchInvite: (WatchInviteItem) -> Unit = {},
    onJoinWatchCode: (String) -> Unit = {},
    onSelectSubTab: (Int) -> Unit = {},
    onOpenFriendLibrary: (FriendUser) -> Unit = {},
    onCloseFriendLibrary: () -> Unit = {},
    onRefreshFriendLibrary: () -> Unit = {},
    onSelectFriendLibraryMode: (Int) -> Unit = {},
    onSelectFriendLibraryList: (String) -> Unit = {},
    onSelectFriendLibraryCollection: (String) -> Unit = {},
    onSelectFriendCollectionDetail: (String?) -> Unit = {},
    onOpenFriendAnimeDetails: (AnimeSearchResult) -> Unit = {},
    onMoveFriendAnimeToMyList: (AnimeSearchResult, String?) -> Unit = { _, _ -> },
    onSendQuickRecommend: (FriendUser, AnimeSearchResult, String) -> Unit = { _, _, _ -> },
    onShowToast: (String) -> Unit = {}
) {
    val viewingFriend = ui.viewingFriend
    if (viewingFriend != null) {
        FriendProfileView(
            friend = viewingFriend,
            ui = ui,
            onBack = onCloseFriendLibrary,
            onRefresh = onRefreshFriendLibrary,
            onSelectMode = onSelectFriendLibraryMode,
            onSelectList = onSelectFriendLibraryList,
            onSelectCollection = onSelectFriendLibraryCollection,
            onSelectCollectionDetail = onSelectFriendCollectionDetail,
            onOpenDetails = onOpenFriendAnimeDetails,
            onMoveToMyList = onMoveFriendAnimeToMyList,
            onSendQuickRecommend = onSendQuickRecommend
        )
        return
    }

    val s = LocalStrings.current
    val glassOn = LocalLiquidGlassEnabled.current
    val activeTab = ui.friendsSubTab
    var addUsername by remember { mutableStateOf("") }
    var joinRoomCode by remember { mutableStateOf("") }
    var confirmRemoveFriend by remember { mutableStateOf<FriendUser?>(null) }

    confirmRemoveFriend?.let { friend ->
        LiquidGlassModal(
            onDismissRequest = { confirmRemoveFriend = null },
            maxWidth = 380.dp
        ) {
            Text(s.removeFriendConfirmTitle, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text("${friend.name}: ${s.removeFriendConfirmBody}", color = AniColors.TextSecondary, fontSize = 13.sp)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                LiquidGlassButton(
                    text = s.cancel,
                    primary = false,
                    onClick = { confirmRemoveFriend = null },
                    modifier = Modifier.weight(1f)
                )
                LiquidGlassButton(
                    text = s.removeFriend,
                    primary = true,
                    onClick = {
                        confirmRemoveFriend = null
                        onRemoveFriend(friend.id)
                    },
                    modifier = Modifier.weight(1.2f)
                )
            }
        }
    }

    val rootScrollState = rememberPreservedScrollState(key = "friends_root:$activeTab")
    Column(
        modifier = Modifier
            .fillMaxSize()
            .screenCanvasBackground()
            .verticalScroll(rootScrollState)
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
                        shape = AniButtonShape,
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
                badgeCount = ui.unreadRecommendationsCount + ui.pendingWatchInvitesCount,
                selected = activeTab == 0,
                onClick = { onSelectSubTab(0) },
                modifier = Modifier.weight(1f)
            )
            FriendsSubTabChip(
                label = s.friendsTab,
                icon = Icons.Rounded.Group,
                badgeCount = ui.pendingFriendRequestsCount,
                selected = activeTab == 1,
                onClick = { onSelectSubTab(1) },
                modifier = Modifier.weight(1f)
            )
        }

        if (activeTab == 0) {
            // INBOX TAB
            // Compact Watch Party Join-by-Code Fallback Bar
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlassSurface(
                        tier = GlassTier.Card,
                        shape = RoundedCornerShape(AniRadii.Card),
                        solidFill = AniColors.BgSurface,
                        solidBorder = AniColors.BorderSubtle
                    )
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Rounded.LiveTv, null, tint = AniColors.AccentHover, modifier = Modifier.size(17.dp))
                    Text(s.watchParty, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = joinRoomCode,
                        onValueChange = { joinRoomCode = it.uppercase().take(12) },
                        placeholder = { Text(s.watchPartyJoinByCodeHint, color = AniColors.TextMuted, fontSize = 12.sp) },
                        singleLine = true,
                        colors = aniTextFieldColors(),
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        shape = AniButtonShape,
                        onClick = {
                            val code = joinRoomCode.trim()
                            if (code.isNotEmpty()) {
                                joinRoomCode = ""
                                onJoinWatchCode(code)
                            }
                        },
                        enabled = !ui.watchPartyBusy && joinRoomCode.trim().length >= 4,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AniColors.Accent,
                            contentColor = AniColors.OnAccent
                        ),
                        modifier = Modifier.height(50.dp)
                    ) {
                        Text(s.watchPartyJoinByCodeBtn, fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
                    }
                }
            }

            // Active Watch Party Invites
            if (ui.watchInvites.isNotEmpty()) {
                for (inv in ui.watchInvites) {
                    WatchPartyInviteCard(
                        invite = inv,
                        busy = ui.watchPartyBusy,
                        onOpenSenderProfile = {
                            val match = ui.friends.firstOrNull { it.id.equals(inv.senderId, ignoreCase = true) }
                            if (match != null) onOpenFriendLibrary(match)
                            else onShowToast(s.acceptFriendFirstHint)
                        },
                        onJoin = { onJoinWatchInvite(inv) },
                        onDismiss = { onDismissWatchInvite(inv) }
                    )
                }
            }

            if (ui.recommendations.isEmpty() && ui.watchInvites.isEmpty() && !ui.socialLoading) {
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
                        onOpenSenderProfile = {
                            val match = ui.friends.firstOrNull { it.id.equals(rec.senderId, ignoreCase = true) }
                            if (match != null) onOpenFriendLibrary(match)
                            else onShowToast(s.acceptFriendFirstHint)
                        },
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
                        shape = AniButtonShape,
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
                                .clickable { onShowToast(s.acceptFriendFirstHint) }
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
                                .clickable { onOpenFriendLibrary(f) }
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            AvatarCircle(avatar = f.avatar, name = f.name, isAdmin = false, size = 38.dp)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(f.name, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("@${f.id}", color = AniColors.TextMuted, fontSize = 11.5.sp)
                            }
                            OutlinedButton(
                                shape = AniButtonShape,
                                onClick = { onOpenFriendLibrary(f) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.height(32.dp)
                            ) {
                                Icon(Icons.Rounded.Person, null, tint = AniColors.AccentHover, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(s.viewProfile, color = AniColors.TextPrimary, fontSize = 11.sp, maxLines = 1)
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
private fun FriendProfileView(
    friend: FriendUser,
    ui: UiState,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onSelectMode: (Int) -> Unit,
    onSelectList: (String) -> Unit,
    onSelectCollection: (String) -> Unit,
    onSelectCollectionDetail: (String?) -> Unit,
    onOpenDetails: (AnimeSearchResult) -> Unit,
    onMoveToMyList: (AnimeSearchResult, String?) -> Unit,
    onSendQuickRecommend: (FriendUser, AnimeSearchResult, String) -> Unit
) {
    val s = LocalStrings.current
    val mode = ui.friendLibraryMode.coerceIn(0, 1) // 0 = Lists, 1 = Collections
    val friendLib = ui.viewingFriendLibrary
    var showSharedTitles by remember(friend.id, ui.friendLibrarySessionId) { mutableStateOf(false) }
    var showQuickRecommend by remember(friend.id) { mutableStateOf(false) }
    var listsMediaFilter by rememberSaveable(friend.id, ui.friendLibrarySessionId) { mutableStateOf(MediaFilter.All) }
    var colsMediaFilter by rememberSaveable(friend.id, ui.friendLibrarySessionId) { mutableStateOf(MediaFilter.All) }

    if (showQuickRecommend) {
        QuickRecommendFriendModal(
            friend = friend,
            ui = ui,
            onDismiss = { showQuickRecommend = false },
            onSend = { anime, note ->
                onSendQuickRecommend(friend, anime, note)
                showQuickRecommend = false
            }
        )
    }

    val scrollState = rememberPreservedScrollState(key = "friend_profile:${ui.friendLibrarySessionId}")
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .screenCanvasBackground()
    ) {
        val gridCols = when {
            maxWidth >= 840.dp -> 4
            maxWidth >= 600.dp -> 3
            else -> 2
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Profile Header Card
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlassSurface(
                        tier = GlassTier.Card,
                        shape = RoundedCornerShape(AniRadii.Card),
                        solidFill = AniColors.HeroBg,
                        solidBorder = AniColors.BorderSubtle
                    )
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier
                                .size(36.dp)
                                .liquidGlassSurface(
                                    tier = GlassTier.Chip,
                                    shape = CircleShape,
                                    solidFill = AniColors.BgElevated,
                                    solidBorder = AniColors.BorderSubtle
                                )
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, s.backToFriends, tint = AniColors.TextPrimary, modifier = Modifier.size(19.dp))
                        }
                        Text(
                            s.friendProfileTitle,
                            color = AniColors.TextSecondary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                    }
                    IconButton(
                        onClick = onRefresh,
                        enabled = !ui.friendLibraryLoading,
                        modifier = Modifier
                            .size(36.dp)
                            .liquidGlassSurface(
                                tier = GlassTier.Chip,
                                shape = CircleShape,
                                solidFill = AniColors.BgElevated,
                                solidBorder = AniColors.BorderSubtle
                            )
                    ) {
                        if (ui.friendLibraryLoading) {
                            CircularProgressIndicator(color = AniColors.Accent, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                        } else {
                            Icon(Icons.Rounded.Refresh, s.refresh, tint = AniColors.TextPrimary, modifier = Modifier.size(18.dp))
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    AvatarCircle(avatar = friend.avatar, name = friend.name, isAdmin = false, size = 60.dp)
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            friend.name.ifBlank { friend.id },
                            color = AniColors.TextPrimary,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 19.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text("@${friend.id}", color = AniColors.TextMuted, fontSize = 12.5.sp, maxLines = 1)
                    }
                    if (!ui.viewingFriendLocked) {
                        Button(
                            shape = AniButtonShape,
                            onClick = { showQuickRecommend = true },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AniColors.Accent,
                                contentColor = AniColors.OnAccent
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.Send, null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(5.dp))
                            Text(s.quickRecommendBtn, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1)
                        }
                    }
                }
            }

            if (ui.friendLibraryLoading && friendLib == null && !ui.viewingFriendLocked) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(color = AniColors.Accent, strokeWidth = 3.dp)
                        Text(s.loadingFriendLibrary, color = AniColors.TextSecondary, fontSize = 13.sp)
                    }
                }
            } else if (ui.friendLibraryError != null && friendLib == null && !ui.viewingFriendLocked) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlassSurface(
                            tier = GlassTier.Card,
                            shape = RoundedCornerShape(AniRadii.Card),
                            solidFill = AniColors.BgSurface,
                            solidBorder = AniColors.BorderSubtle
                        )
                        .padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(ui.friendLibraryError, color = AniColors.ErrorText, fontSize = 13.sp)
                    Button(
                        shape = AniButtonShape,
                        onClick = onRefresh,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AniColors.Accent,
                            contentColor = AniColors.OnAccent
                        )
                    ) {
                        Icon(Icons.Rounded.Refresh, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(s.retry, fontWeight = FontWeight.Bold)
                    }
                }
            } else if (ui.viewingFriendLocked) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlassSurface(
                            tier = GlassTier.Card,
                            shape = RoundedCornerShape(AniRadii.Card),
                            solidFill = AniColors.BgSurface,
                            solidBorder = AniColors.BorderSubtle
                        )
                        .padding(horizontal = 20.dp, vertical = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(54.dp)
                            .clip(CircleShape)
                            .background(AniColors.BgElevated)
                            .border(1.dp, AniColors.BorderSubtle, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Rounded.Lock,
                            contentDescription = null,
                            tint = AniColors.AccentHover,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                    Text(
                        s.friendProfileLockedTitle,
                        color = AniColors.TextPrimary,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 16.sp
                    )
                    Text(
                        s.friendProfileLockedSubtitle,
                        color = AniColors.TextSecondary,
                        fontSize = 13.sp,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                }
            } else if (friendLib != null) {
                if (!ui.friendLibraryError.isNullOrBlank()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .liquidGlassSurface(
                                tier = GlassTier.Card,
                                shape = RoundedCornerShape(AniRadii.Tile),
                                solidFill = AniColors.DestructiveFill.copy(alpha = 0.25f),
                                solidBorder = AniColors.ErrorText.copy(alpha = 0.45f)
                            )
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            ui.friendLibraryError,
                            color = AniColors.ErrorText,
                            fontSize = 12.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onRefresh) {
                            Text(s.retry, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    }
                }

                // 2. Taste Match Banner
                val tasteMatch = remember(ui.library, ui.history, friendLib, ui.viewingFriendHistory) {
                    WatchStatsCalculator.computeTasteMatch(
                        myLibrary = ui.library,
                        myHistory = ui.history,
                        friendLibrary = friendLib,
                        friendHistory = ui.viewingFriendHistory
                    )
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlassSurface(
                            tier = GlassTier.Card,
                            shape = RoundedCornerShape(AniRadii.Card),
                            accentBorder = AniColors.Accent.copy(alpha = 0.48f),
                            solidFill = AniColors.BgSurface,
                            solidBorder = AniColors.BorderSubtle
                        )
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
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
                            Icon(Icons.Rounded.Favorite, null, tint = AniColors.AccentHover, modifier = Modifier.size(18.dp))
                            Column {
                                Text(s.tasteMatchTitle, color = AniColors.TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 14.5.sp)
                                val summary = if (tasteMatch.sharedTitles.isNotEmpty()) {
                                    "${tasteMatch.percent}% • ${tasteMatch.sharedTitles.size} ${s.tasteMatchSharedSuffix}"
                                } else {
                                    s.tasteMatchEmpty
                                }
                                Text(summary, color = AniColors.AccentHover, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                            }
                        }
                        if (tasteMatch.sharedTitles.isNotEmpty()) {
                            OutlinedButton(
                                shape = AniButtonShape,
                                onClick = { showSharedTitles = !showSharedTitles },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.height(32.dp)
                            ) {
                                Text(s.tasteMatchPreviewToggle, color = AniColors.TextPrimary, fontSize = 11.sp)
                                Spacer(Modifier.width(4.dp))
                                Icon(
                                    if (showSharedTitles) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                    null,
                                    tint = AniColors.TextSecondary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(AniRadii.Pill))
                            .background(AniColors.TrackBg)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth((tasteMatch.percent / 100f).coerceIn(0.04f, 1f))
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(AniRadii.Pill))
                                .background(AniColors.Accent)
                        )
                    }

                    if (showSharedTitles && tasteMatch.sharedTitles.isNotEmpty()) {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            items(tasteMatch.sharedTitles.take(15), key = { it.anilistId }) { shared ->
                                Column(
                                    modifier = Modifier
                                        .width(96.dp)
                                        .clickable { onOpenDetails(shared) },
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    PosterCard(
                                        coverUrl = shared.thumbnailUrl(),
                                        title = shared.title,
                                        compact = true,
                                        onClick = { onOpenDetails(shared) }
                                    )
                                    Text(
                                        shared.title,
                                        color = AniColors.TextPrimary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }

                // 3. Watch Stats Card (Reused)
                val friendStats = remember(friendLib, ui.viewingFriendHistory) {
                    WatchStatsCalculator.computeForFriend(friendLib, ui.viewingFriendHistory)
                }
                WatchStatsCard(stats = friendStats, onOpenDetails = onOpenDetails)

                // 4. Lists & Collections Tabs
                val totalListItems = friendLib.statusLists.sumOf { list ->
                    list.items.asSequence().map { it.trim() }.filter { it.isNotBlank() }.distinct().count()
                }
                val totalColItems = friendLib.collections.sumOf { col ->
                    col.items.asSequence().map { it.trim() }.filter { it.isNotBlank() }.distinct().count()
                }

                LiquidGlassSegmentedControl(
                    options = listOf(
                        0 to "${s.friendListsSection} ($totalListItems)",
                        1 to "${s.friendCollectionsSection} ($totalColItems)"
                    ),
                    selected = mode,
                    onSelect = onSelectMode,
                    modifier = Modifier.fillMaxWidth()
                )

                if (mode == 0) {
                    val lists = friendLib.statusLists
                    if (lists.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .liquidGlassSurface(tier = GlassTier.Card, shape = RoundedCornerShape(AniRadii.Card))
                                .padding(20.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(s.friendNoLists, color = AniColors.TextSecondary, fontSize = 13.5.sp)
                        }
                    } else {
                        val activeList = lists.firstOrNull { it.id == ui.friendLibrarySelectedListId }
                            ?: lists.firstOrNull { it.items.isNotEmpty() }
                            ?: lists.first()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            for (sl in lists) {
                                val active = sl.id == activeList.id
                                val itemCount = sl.items.asSequence().map { it.trim() }.filter { it.isNotBlank() }.distinct().count()
                                Box(
                                    modifier = Modifier
                                        .then(
                                            if (active) {
                                                Modifier
                                                    .clip(RoundedCornerShape(AniRadii.Pill))
                                                    .background(AniColors.Accent)
                                                    .border(1.dp, AniColors.AccentHover, RoundedCornerShape(AniRadii.Pill))
                                            } else {
                                                Modifier.liquidGlassSurface(
                                                    tier = GlassTier.Chip,
                                                    shape = RoundedCornerShape(AniRadii.Pill),
                                                    solidFill = AniColors.BgElevated,
                                                    solidBorder = AniColors.BorderSubtle
                                                )
                                            }
                                        )
                                        .clickable { onSelectList(sl.id) }
                                        .padding(horizontal = 12.dp, vertical = 7.dp)
                                ) {
                                    Text(
                                        "${s.localizeListName(sl.id, sl.name)} ($itemCount)",
                                        color = if (active) AniColors.OnAccent else Color.White,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.5.sp
                                    )
                                }
                            }
                        }

                        val itemsList = remember(activeList.id, activeList.items) {
                            activeList.items.asSequence().map { it.trim() }.filter { it.isNotBlank() }.distinct().toList()
                        }
                        val listFilterCounts = remember(itemsList, friendLib.catalog, ui.library.catalog) {
                            computeMediaFilterCounts(itemsList) { rawId ->
                                val cleanId = rawId.removePrefix("al:").trim()
                                val cat = friendLib.catalog[rawId]
                                    ?: friendLib.catalog[cleanId]
                                    ?: friendLib.catalog["al:$cleanId"]
                                    ?: ui.library.catalog[rawId]
                                    ?: ui.library.catalog[cleanId]
                                resolveMediaKindForFilter(rawId, cat)
                            }
                        }
                        MediaFilterPillsBar(
                            selected = listsMediaFilter,
                            onSelect = { listsMediaFilter = it },
                            counts = listFilterCounts
                        )
                        val filteredListItems = remember(itemsList, listsMediaFilter, friendLib.catalog, ui.library.catalog) {
                            if (listsMediaFilter == MediaFilter.All) {
                                itemsList
                            } else {
                                itemsList.filter { rawId ->
                                    val cleanId = rawId.removePrefix("al:").trim()
                                    val cat = friendLib.catalog[rawId]
                                        ?: friendLib.catalog[cleanId]
                                        ?: friendLib.catalog["al:$cleanId"]
                                        ?: ui.library.catalog[rawId]
                                        ?: ui.library.catalog[cleanId]
                                    listsMediaFilter.matches(resolveMediaKindForFilter(rawId, cat))
                                }
                            }
                        }
                        if (itemsList.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .liquidGlassSurface(tier = GlassTier.Card, shape = RoundedCornerShape(AniRadii.Card))
                                    .padding(20.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(s.friendEmptyList, color = AniColors.TextSecondary, fontSize = 13.5.sp)
                            }
                        } else if (filteredListItems.isEmpty()) {
                            val emptyMsg = when (listsMediaFilter) {
                                MediaFilter.Anime -> s.emptyFilterAnimeList
                                MediaFilter.Movie -> s.emptyFilterMoviesList
                                MediaFilter.Series -> s.emptyFilterSeriesList
                                MediaFilter.All -> s.friendEmptyList
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .liquidGlassSurface(tier = GlassTier.Card, shape = RoundedCornerShape(AniRadii.Card))
                                    .padding(20.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(emptyMsg, color = AniColors.TextSecondary, fontSize = 13.5.sp)
                            }
                        } else {
                            FriendMediaChunkedGrid(
                                itemsList = filteredListItems,
                                cols = gridCols,
                                isListMode = true,
                                friendLib = friendLib,
                                ui = ui,
                                onOpenDetails = onOpenDetails,
                                onMoveToMyList = onMoveToMyList
                            )
                        }
                    }
                } else {
                    val cols = friendLib.collections
                    if (cols.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .liquidGlassSurface(tier = GlassTier.Card, shape = RoundedCornerShape(AniRadii.Card))
                                .padding(20.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(s.friendNoCollections, color = AniColors.TextSecondary, fontSize = 13.5.sp)
                        }
                    } else {
                        val detailCol = ui.friendLibrarySelectedDetailColId?.let { id ->
                            cols.firstOrNull { it.id == id }
                        }
                        if (detailCol == null) {
                            val colOverviewCounts = remember(cols, friendLib.catalog, ui.library.catalog) {
                                var animeCols = 0
                                var movieCols = 0
                                var seriesCols = 0
                                for (col in cols) {
                                    var hasAnime = false
                                    var hasMovie = false
                                    var hasSeries = false
                                    for (rawId in col.items) {
                                        val cleanId = rawId.removePrefix("al:").trim()
                                        val cat = friendLib.catalog[rawId]
                                            ?: friendLib.catalog[cleanId]
                                            ?: friendLib.catalog["al:$cleanId"]
                                            ?: ui.library.catalog[rawId]
                                            ?: ui.library.catalog[cleanId]
                                        when (resolveMediaKindForFilter(rawId, cat)) {
                                            MediaKind.Anime -> hasAnime = true
                                            MediaKind.Movie -> hasMovie = true
                                            MediaKind.Series -> hasSeries = true
                                        }
                                    }
                                    if (hasAnime) animeCols++
                                    if (hasMovie) movieCols++
                                    if (hasSeries) seriesCols++
                                }
                                MediaFilterCounts(
                                    all = cols.size,
                                    anime = animeCols,
                                    movie = movieCols,
                                    series = seriesCols
                                )
                            }
                            MediaFilterPillsBar(
                                selected = colsMediaFilter,
                                onSelect = { colsMediaFilter = it },
                                counts = colOverviewCounts
                            )
                            val filteredCols = remember(cols, colsMediaFilter, friendLib.catalog, ui.library.catalog) {
                                if (colsMediaFilter == MediaFilter.All) {
                                    cols
                                } else {
                                    cols.filter { col ->
                                        col.items.any { rawId ->
                                            val cleanId = rawId.removePrefix("al:").trim()
                                            val cat = friendLib.catalog[rawId]
                                                ?: friendLib.catalog[cleanId]
                                                ?: friendLib.catalog["al:$cleanId"]
                                                ?: ui.library.catalog[rawId]
                                                ?: ui.library.catalog[cleanId]
                                            colsMediaFilter.matches(resolveMediaKindForFilter(rawId, cat))
                                        }
                                    }
                                }
                            }
                            if (filteredCols.isEmpty()) {
                                val emptyMsg = when (colsMediaFilter) {
                                    MediaFilter.Anime -> s.emptyFilterCollectionsOverviewAnime
                                    MediaFilter.Movie -> s.emptyFilterCollectionsOverviewMovies
                                    MediaFilter.Series -> s.emptyFilterCollectionsOverviewSeries
                                    MediaFilter.All -> s.friendNoCollections
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .liquidGlassSurface(tier = GlassTier.Card, shape = RoundedCornerShape(AniRadii.Card))
                                        .padding(20.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(emptyMsg, color = AniColors.TextSecondary, fontSize = 13.5.sp)
                                }
                            } else {
                                val colCols = if (gridCols >= 4) 3 else 2
                                val colRows = filteredCols.chunked(colCols)
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    for (row in colRows) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                                        ) {
                                            for (col in row) {
                                                FriendCollectionMosaicCard(
                                                    col = col,
                                                    friendLib = friendLib,
                                                    ui = ui,
                                                    modifier = Modifier.weight(1f),
                                                    onClick = {
                                                        onSelectCollection(col.id)
                                                        onSelectCollectionDetail(col.id)
                                                    }
                                                )
                                            }
                                            repeat(colCols - row.size) {
                                                Spacer(Modifier.weight(1f))
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedButton(
                                    shape = AniButtonShape,
                                    onClick = { onSelectCollectionDetail(null) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier.height(34.dp)
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = AniColors.TextPrimary, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(s.backToCollections, color = AniColors.TextPrimary, fontSize = 12.sp)
                                }
                                Text(
                                    s.localizeCollectionName(detailCol.id, detailCol.name),
                                    color = AniColors.TextPrimary,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 16.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                StatusPill("${detailCol.items.distinct().size}", AniColors.BadgeArabic)
                            }
                            val itemsList = remember(detailCol.id, detailCol.items) {
                                detailCol.items.asSequence().map { it.trim() }.filter { it.isNotBlank() }.distinct().toList()
                            }
                            val colDetailCounts = remember(itemsList, friendLib.catalog, ui.library.catalog) {
                                computeMediaFilterCounts(itemsList) { rawId ->
                                    val cleanId = rawId.removePrefix("al:").trim()
                                    val cat = friendLib.catalog[rawId]
                                        ?: friendLib.catalog[cleanId]
                                        ?: friendLib.catalog["al:$cleanId"]
                                        ?: ui.library.catalog[rawId]
                                        ?: ui.library.catalog[cleanId]
                                    resolveMediaKindForFilter(rawId, cat)
                                }
                            }
                            MediaFilterPillsBar(
                                selected = colsMediaFilter,
                                onSelect = { colsMediaFilter = it },
                                counts = colDetailCounts
                            )
                            val filteredColItems = remember(itemsList, colsMediaFilter, friendLib.catalog, ui.library.catalog) {
                                if (colsMediaFilter == MediaFilter.All) {
                                    itemsList
                                } else {
                                    itemsList.filter { rawId ->
                                        val cleanId = rawId.removePrefix("al:").trim()
                                        val cat = friendLib.catalog[rawId]
                                            ?: friendLib.catalog[cleanId]
                                            ?: friendLib.catalog["al:$cleanId"]
                                            ?: ui.library.catalog[rawId]
                                            ?: ui.library.catalog[cleanId]
                                        colsMediaFilter.matches(resolveMediaKindForFilter(rawId, cat))
                                    }
                                }
                            }
                            if (itemsList.isEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .liquidGlassSurface(tier = GlassTier.Card, shape = RoundedCornerShape(AniRadii.Card))
                                        .padding(20.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(s.friendEmptyList, color = AniColors.TextSecondary, fontSize = 13.5.sp)
                                }
                            } else if (filteredColItems.isEmpty()) {
                                val emptyMsg = when (colsMediaFilter) {
                                    MediaFilter.Anime -> s.emptyFilterAnimeCollection
                                    MediaFilter.Movie -> s.emptyFilterMoviesCollection
                                    MediaFilter.Series -> s.emptyFilterSeriesCollection
                                    MediaFilter.All -> s.friendEmptyList
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .liquidGlassSurface(tier = GlassTier.Card, shape = RoundedCornerShape(AniRadii.Card))
                                        .padding(20.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(emptyMsg, color = AniColors.TextSecondary, fontSize = 13.5.sp)
                                }
                            } else {
                                FriendMediaChunkedGrid(
                                    itemsList = filteredColItems,
                                    cols = gridCols,
                                    isListMode = false,
                                    friendLib = friendLib,
                                    ui = ui,
                                    onOpenDetails = onOpenDetails,
                                    onMoveToMyList = onMoveToMyList
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(LocalFloatingNavBottomPadding.current))
        }
    }
}

@Composable
private fun FriendCollectionMosaicCard(
    col: com.anigui.app.data.AnimeCollection,
    friendLib: com.anigui.app.data.LibraryState,
    ui: UiState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val s = LocalStrings.current
    val ctx = LocalContext.current
    val distinctIds = remember(col.items) { col.items.map { it.trim() }.filter { it.isNotBlank() }.distinct() }
    val previewUrls = remember(distinctIds, friendLib.catalog, ui.library.catalog) {
        distinctIds.take(4).map { rawId ->
            val cleanId = rawId.removePrefix("al:").trim()
            val anime = friendLib.catalog[rawId] ?: friendLib.catalog[cleanId] ?: ui.library.catalog[cleanId]
            anime?.thumbnailUrl()
        }
    }
    Column(
        modifier = modifier
            .liquidGlassSurface(
                tier = GlassTier.Card,
                shape = RoundedCornerShape(AniRadii.Card),
                solidFill = AniColors.BgSurface,
                solidBorder = AniColors.BorderSubtle
            )
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1.15f)
                .clip(RoundedCornerShape(AniRadii.Tile))
                .background(AniColors.BgElevated)
        ) {
            if (previewUrls.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Bookmark, null, tint = AniColors.TextMuted, modifier = Modifier.size(30.dp))
                }
            } else {
                Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        for (slot in 0..1) {
                            val u = previewUrls.getOrNull(slot)
                            Box(modifier = Modifier.weight(1f).fillMaxSize().background(AniColors.BgSurface)) {
                                if (!u.isNullOrBlank()) {
                                    AsyncImage(
                                        model = ImageRequest.Builder(ctx).data(u).size(180, 220).memoryCachePolicy(CachePolicy.ENABLED).build(),
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            }
                        }
                    }
                    Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        for (slot in 2..3) {
                            val u = previewUrls.getOrNull(slot)
                            Box(modifier = Modifier.weight(1f).fillMaxSize().background(AniColors.BgSurface)) {
                                if (!u.isNullOrBlank()) {
                                    AsyncImage(
                                        model = ImageRequest.Builder(ctx).data(u).size(180, 220).memoryCachePolicy(CachePolicy.ENABLED).build(),
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        Text(
            text = s.localizeCollectionName(col.id, col.name),
            color = AniColors.TextPrimary,
            fontWeight = FontWeight.Bold,
            fontSize = 13.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = "${distinctIds.size} ${s.itemsCountLabel}",
            color = AniColors.AccentHover,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun FriendMediaChunkedGrid(
    itemsList: List<String>,
    cols: Int,
    isListMode: Boolean,
    friendLib: com.anigui.app.data.LibraryState,
    ui: UiState,
    onOpenDetails: (AnimeSearchResult) -> Unit,
    onMoveToMyList: (AnimeSearchResult, String?) -> Unit
) {
    val s = LocalStrings.current
    val rows = remember(itemsList, cols) { itemsList.chunked(cols) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        for (row in rows) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                for (rawId in row) {
                    val cleanId = rawId.removePrefix("al:").trim()
                    val anime = friendLib.catalog[rawId]
                        ?: friendLib.catalog[cleanId]
                        ?: friendLib.catalog["al:$cleanId"]
                        ?: ui.library.catalog[rawId]
                        ?: ui.library.catalog[cleanId]
                        ?: run {
                            val k = when {
                                cleanId.startsWith("mv_") -> MediaKind.Movie
                                cleanId.startsWith("tv_") -> MediaKind.Series
                                else -> MediaKind.Anime
                            }
                            AnimeSearchResult(
                                animeId = if (k.isCinema()) cleanId else "$cleanId::",
                                anilistId = cleanId,
                                title = "Anime #$cleanId",
                                mediaKind = k
                            )
                        }
                    val topBadge = if (isListMode) {
                        anime.averageScore?.let { "$it%" }
                    } else {
                        (friendLib.statusListFor(rawId) ?: friendLib.statusListFor(cleanId))
                            ?.let { s.localizeListName(it.id, it.name) }
                    }
                    val topBadgeIcon = if (isListMode && anime.averageScore != null) Icons.Rounded.Star else null
                    val myList = ui.library.statusListFor(cleanId) ?: ui.library.statusListFor(rawId)
                    var moveMenu by remember(cleanId) { mutableStateOf(false) }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .liquidGlassSurface(
                                tier = GlassTier.Card,
                                shape = RoundedCornerShape(AniRadii.Card),
                                solidFill = AniColors.BgSurface,
                                solidBorder = AniColors.BorderSubtle
                            )
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        PosterCard(
                            coverUrl = anime.thumbnailUrl(),
                            title = anime.title,
                            topBadge = topBadge,
                            topBadgeIcon = topBadgeIcon,
                            onClick = { onOpenDetails(anime) }
                        )
                        Text(
                            anime.title,
                            color = AniColors.TextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            minLines = 2,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Box {
                            OutlinedButton(
                                shape = AniButtonShape,
                                onClick = { moveMenu = true },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(32.dp)
                            ) {
                                Icon(
                                    Icons.Default.SwapHoriz,
                                    null,
                                    tint = if (myList != null) AniColors.AccentHover else AniColors.TextSecondary,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    myList?.let { s.localizeListName(it.id, it.name) } ?: s.addToList,
                                    color = AniColors.TextPrimary,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            DropdownMenu(
                                expanded = moveMenu,
                                onDismissRequest = { moveMenu = false },
                                modifier = Modifier.background(AniColors.BgElevated)
                            ) {
                                ui.library.statusLists.forEach { target ->
                                    if (myList?.id != target.id) {
                                        DropdownMenuItem(
                                            text = { Text(s.localizeListName(target.id, target.name), color = AniColors.TextPrimary) },
                                            onClick = {
                                                moveMenu = false
                                                onMoveToMyList(anime, target.id)
                                            }
                                        )
                                    }
                                }
                                if (myList != null) {
                                    DropdownMenuItem(
                                        text = { Text(s.removeFromLists, color = AniColors.ErrorText) },
                                        onClick = {
                                            moveMenu = false
                                            onMoveToMyList(anime, null)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
                repeat(cols - row.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun QuickRecommendFriendModal(
    friend: FriendUser,
    ui: UiState,
    onDismiss: () -> Unit,
    onSend: (AnimeSearchResult, String) -> Unit
) {
    val s = LocalStrings.current
    val glassOn = LocalLiquidGlassEnabled.current
    var query by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    val candidates = remember(ui.library, ui.history) {
        val out = linkedMapOf<String, AnimeSearchResult>()
        ui.library.statusLists.forEach { sl ->
            sl.items.forEach { raw ->
                val cid = raw.removePrefix("al:").trim()
                ui.library.catalog[cid]?.let { out.putIfAbsent(cid, it) }
            }
        }
        ui.library.collections.forEach { col ->
            col.items.forEach { raw ->
                val cid = raw.removePrefix("al:").trim()
                ui.library.catalog[cid]?.let { out.putIfAbsent(cid, it) }
            }
        }
        ui.history.forEach { h ->
            val cid = h.anilistId.removePrefix("al:").trim()
            if (!out.containsKey(cid)) {
                ui.library.catalog[cid]?.let { out[cid] = it }
            }
        }
        out.values.toList()
    }
    val filtered = remember(candidates, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) candidates.take(30)
        else candidates.filter {
            it.title.lowercase().contains(q) || it.romajiTitle.lowercase().contains(q)
        }.take(30)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.65f))
                .clickable(onClick = onDismiss)
                .padding(18.dp),
            contentAlignment = Alignment.Center
        ) {
            LiquidGlassSurface(
                tier = LiquidGlassTier.OpticalFloating,
                shape = RoundedCornerShape(AniRadii.Modal),
                cornerRadiusDp = AniRadii.Modal,
                scrimAlpha = 0.28f,
                solidFill = AniColors.BgSurface,
                solidBorder = AniColors.BorderStrong,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 540.dp)
                    .clickable(enabled = false) {}
            ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        "${s.quickRecommendTitle}: ${friend.name}",
                        color = AniColors.TextPrimary,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Rounded.Close, s.close, tint = AniColors.TextSecondary)
                    }
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text(s.searchPlaceholder, color = AniColors.TextMuted, fontSize = 12.sp) },
                    singleLine = true,
                    colors = aniTextFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it.take(80) },
                    placeholder = { Text(s.shareNoteHint, color = AniColors.TextMuted, fontSize = 12.sp) },
                    singleLine = true,
                    colors = aniTextFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                if (filtered.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .padding(vertical = 24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(s.quickRecommendEmpty, color = AniColors.TextSecondary, fontSize = 13.sp)
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(filtered, key = { it.anilistId }) { item ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .liquidGlassSurface(
                                        tier = GlassTier.Elevated,
                                        shape = RoundedCornerShape(AniRadii.Tile),
                                        solidFill = AniColors.BgElevated,
                                        solidBorder = AniColors.BorderSubtle
                                    )
                                    .clickable { onSend(item, note.trim()) }
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    item.title,
                                    color = AniColors.TextPrimary,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Icon(Icons.AutoMirrored.Rounded.Send, null, tint = AniColors.AccentHover, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
            }
        }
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
private fun WatchPartyInviteCard(
    invite: WatchInviteItem,
    busy: Boolean,
    onOpenSenderProfile: () -> Unit = {},
    onJoin: () -> Unit,
    onDismiss: () -> Unit
) {
    val s = LocalStrings.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .liquidGlassSurface(
                tier = GlassTier.Card,
                shape = RoundedCornerShape(AniRadii.Card),
                accentBorder = AniColors.Accent.copy(alpha = 0.72f),
                solidFill = AniColors.BgSurface,
                solidBorder = AniColors.Accent
            )
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AvatarCircle(
                avatar = invite.senderAvatar,
                name = invite.senderName,
                isAdmin = false,
                size = 30.dp,
                modifier = Modifier.clickable(onClick = onOpenSenderProfile)
            )
            Column(modifier = Modifier.weight(1f).clickable(onClick = onOpenSenderProfile)) {
                Text(
                    "«${invite.senderName} ${s.watchPartyInvitesYouToWatch} ${invite.title}»",
                    color = AniColors.TextPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.5.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            StatusPill(s.watchParty, AniColors.Accent, textColor = AniColors.OnAccent, solid = true)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!invite.posterUrl.isNullOrBlank()) {
                PosterCard(
                    coverUrl = invite.posterUrl,
                    title = invite.title,
                    compact = true,
                    modifier = Modifier.width(54.dp),
                    onClick = onJoin
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(
                    invite.title,
                    color = AniColors.TextPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusPill(invite.mediaType.uppercase(), AniColors.Accent)
                    if (invite.episodeLabel.isNotBlank()) {
                        StatusPill("${s.episodeShort} ${invite.episodeLabel}", AniColors.BadgeArabic)
                    }
                    StatusPill(invite.roomId, AniColors.TextSecondary)
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                shape = AniButtonShape,
                onClick = onJoin,
                enabled = !busy,
                colors = ButtonDefaults.buttonColors(
                    containerColor = AniColors.Accent,
                    contentColor = AniColors.OnAccent
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier.weight(1f).height(38.dp)
            ) {
                Icon(Icons.Rounded.PlayArrow, null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(s.watchPartyJoinNow, fontWeight = FontWeight.ExtraBold, fontSize = 12.5.sp)
            }
            OutlinedButton(
                shape = AniButtonShape,
                onClick = onDismiss,
                enabled = !busy,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier.weight(0.75f).height(38.dp)
            ) {
                Text(s.watchPartyIgnore, color = AniColors.TextSecondary, fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
            }
        }
    }
}

@Composable
private fun RecommendationCard(
    rec: RecommendationItem,
    ui: UiState,
    onOpenSenderProfile: () -> Unit = {},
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
                modifier = Modifier
                    .weight(1f)
                    .clickable(onClick = onOpenSenderProfile)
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
                shape = AniButtonShape,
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
                    shape = AniButtonShape,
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
                            text = { Text(s.localizeListName(sl.id, sl.name), fontSize = 13.sp) },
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
            val sheetShape = RoundedCornerShape(topStart = AniRadii.Modal, topEnd = AniRadii.Modal)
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
                            OutlinedButton(onClick = onOpenFriends, modifier = Modifier.fillMaxWidth(), shape = AniButtonShape) {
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
                            shape = AniButtonShape,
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

@Composable
fun WatchPartyLaunchBottomSheet(
    target: WatchPartyLaunchTarget?,
    friends: List<FriendUser>,
    busy: Boolean,
    onDismiss: () -> Unit,
    onOpenFriends: () -> Unit,
    onConfirmLaunch: (List<String>) -> Unit,
    onJoinByCode: (String) -> Unit
) {
    val s = LocalStrings.current
    val glassOn = LocalLiquidGlassEnabled.current
    val theme = LocalAppTheme.current
    var selectedIds by remember(target?.anime?.anilistId, target?.episode) {
        mutableStateOf<Set<String>>(emptySet())
    }
    var joinCode by remember(target?.anime?.anilistId, target?.episode) {
        mutableStateOf("")
    }

    if (target != null) {
        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false
            )
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = true,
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
            visible = true,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(tween(240, easing = FastOutSlowInEasing)) { it } + fadeIn(tween(180)),
            exit = slideOutVertically(tween(190, easing = FastOutSlowInEasing)) { it } + fadeOut(tween(150))
        ) {
            val item = target
            val sheetShape = RoundedCornerShape(topStart = AniRadii.Modal, topEnd = AniRadii.Modal)
            val targetSubtitle = when {
                item.anime.isMovieDisplay() -> item.anime.title
                item.anime.isSeries() -> "${item.anime.title} · ${item.episode}"
                else -> "${item.anime.title} · ${s.episodeShort} ${item.episode}"
            }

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
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Rounded.Group, null, tint = AniColors.AccentHover, modifier = Modifier.size(20.dp))
                            Text(s.watchParty, color = AniColors.TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
                        }
                        IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Rounded.Close, s.close, tint = AniColors.TextSecondary, modifier = Modifier.size(18.dp))
                        }
                    }

                    Text(
                        targetSubtitle,
                        color = AniColors.AccentHover,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .liquidGlassSurface(
                                tier = GlassTier.Elevated,
                                shape = RoundedCornerShape(AniRadii.Tile),
                                solidFill = AniColors.BgElevated,
                                solidBorder = AniColors.BorderSubtle
                            )
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Rounded.Info, null, tint = AniColors.AccentHover, modifier = Modifier.size(16.dp))
                        Text(
                            s.watchPartyCodeAutoHint,
                            color = AniColors.TextSecondary,
                            fontSize = 11.5.sp,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    HorizontalDivider(color = AniColors.BorderSubtle)

                    Text(s.watchPartyInviteFriends, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    if (friends.isEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(s.watchPartyNoFriendsHint, color = AniColors.TextSecondary, fontSize = 12.sp)
                            OutlinedButton(onClick = onOpenFriends, modifier = Modifier.fillMaxWidth(), shape = AniButtonShape) {
                                Icon(Icons.Rounded.Group, null, tint = AniColors.AccentHover, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(s.friendsAndInbox, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold)
                            }
                        }
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 190.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            for (f in friends) {
                                val selected = f.id in selectedIds
                                val canAddMore = selected || selectedIds.size < MAX_WATCH_PARTY_INVITE_RECEIVERS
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
                                        .clickable(enabled = canAddMore) {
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
                    }

                    Button(
                        shape = AniButtonShape,
                        onClick = { onConfirmLaunch(selectedIds.toList()) },
                        enabled = !busy,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AniColors.Accent,
                            contentColor = AniColors.OnAccent
                        ),
                        modifier = Modifier.fillMaxWidth().height(46.dp)
                    ) {
                        if (busy) {
                            CircularProgressIndicator(color = AniColors.OnAccent, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                        } else {
                            Icon(
                                if (selectedIds.isEmpty()) Icons.Rounded.PlayArrow else Icons.AutoMirrored.Rounded.Send,
                                null,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                if (selectedIds.isEmpty()) s.watchPartyStart else "${s.watchPartyStartAndInvite} (${selectedIds.size})",
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    HorizontalDivider(color = AniColors.BorderSubtle)
                    Text(s.watchPartyOrJoinByCode, color = AniColors.TextSecondary, fontSize = 12.sp)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = joinCode,
                            onValueChange = { joinCode = it.uppercase().take(12) },
                            placeholder = { Text(s.watchPartyJoinByCodeHint, color = AniColors.TextMuted, fontSize = 12.sp) },
                            singleLine = true,
                            colors = aniTextFieldColors(),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(
                            shape = AniButtonShape,
                            onClick = {
                                val code = joinCode.trim()
                                onDismiss()
                                onJoinByCode(code)
                            },
                            enabled = !busy && joinCode.trim().length >= 4
                        ) {
                            Text(s.watchPartyJoinByCodeBtn, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
            }
        }
    }
}
