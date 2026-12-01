package com.anigui.app.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.anigui.app.data.DEFAULT_SYNC_SERVER_URL
import com.anigui.app.data.PublicProfile
import com.anigui.app.state.LoginLoadingState
import com.anigui.app.state.UiState

@Composable
fun LoginGateScreen(
    ui: UiState,
    onToggleLanguage: () -> Unit,
    onConnectServer: (String) -> Unit,
    onRefreshUsers: () -> Unit,
    onSelectProfile: (PublicProfile?) -> Unit,
    onSubmitPin: (PublicProfile, String) -> Unit
) {
    val s = LocalStrings.current

    if (ui.loginLoading != null) {
        LoginLoadingOverlay(ui.loginLoading)
        return
    }

    var showSyncDrawer by remember { mutableStateOf(false) }
    var serverInput by remember(ui.syncServerUrl) { mutableStateOf(ui.syncServerUrl) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AniColors.BgCanvas)
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        // Top Header Bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Movie, null, tint = AniColors.Accent, modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(8.dp))
                Text("ANI-GUI", color = AniColors.TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 19.sp)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StatusPill(
                    text = if (ui.cloudConnected) s.cloudSync else s.localProfiles,
                    color = if (ui.cloudConnected) AniColors.BadgeArabic else AniColors.TextSecondary
                )
                IconButton(onClick = onToggleLanguage) {
                    Icon(Icons.Default.Language, null, tint = AniColors.TextPrimary)
                }
                IconButton(onClick = { showSyncDrawer = !showSyncDrawer }) {
                    Icon(Icons.Default.Cloud, null, tint = if (showSyncDrawer) AniColors.Accent else AniColors.TextPrimary)
                }
                if (ui.syncServerUrl.isNotBlank()) {
                    IconButton(onClick = onRefreshUsers) {
                        Icon(Icons.Default.Refresh, null, tint = AniColors.TextPrimary)
                    }
                }
            }
        }

        // Expandable Cloud Sync Server Setup Card
        if (showSyncDrawer) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp)
                    .background(AniColors.BgSurface, RoundedCornerShape(10.dp))
                    .border(1.dp, AniColors.BorderStrong, RoundedCornerShape(10.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(s.syncServer, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                OutlinedTextField(
                    value = serverInput,
                    onValueChange = { serverInput = it },
                    placeholder = { Text(DEFAULT_SYNC_SERVER_URL, color = AniColors.TextMuted, fontSize = 12.sp) },
                    singleLine = true,
                    colors = aniTextFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            onConnectServer(serverInput)
                            showSyncDrawer = false
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = AniColors.Accent),
                        modifier = Modifier.weight(1f)
                    ) { Text(s.connect) }
                    OutlinedButton(
                        onClick = { showSyncDrawer = false },
                        modifier = Modifier.weight(1f)
                    ) { Text(s.close, color = AniColors.TextPrimary) }
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        if (ui.selectedLoginProfile != null) {
            PinEntryCard(
                profile = ui.selectedLoginProfile,
                errorText = ui.errorToast,
                onBack = { onSelectProfile(null) },
                onSubmit = { pin -> onSubmitPin(ui.selectedLoginProfile, pin) }
            )
        } else {
            // Who's Watching Grid
            Text(
                s.whosWatching,
                color = AniColors.TextPrimary,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 28.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp)
            )

            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 148.dp),
                contentPadding = PaddingValues(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f)
            ) {
                items(ui.profiles, key = { it.id }) { prof ->
                    Column(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(AniColors.BgSurface)
                            .border(1.dp, if (prof.isAdmin) AniColors.Accent.copy(alpha = 0.55f) else AniColors.BorderSubtle, RoundedCornerShape(12.dp))
                            .clickable { onSelectProfile(prof) }
                            .padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AvatarCircle(
                            avatar = prof.avatar,
                            name = prof.name,
                            isAdmin = prof.isAdmin,
                            size = 84.dp
                        )
                        Text(
                            prof.name,
                            color = AniColors.TextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (prof.isAdmin) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(AniColors.AccentSubtle)
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Icon(Icons.Default.Star, null, tint = AniColors.AccentHover, modifier = Modifier.size(12.dp))
                                Text(s.admin, color = AniColors.AccentHover, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        } else {
                            Text(s.pin4Digit, color = AniColors.TextMuted, fontSize = 11.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PinEntryCard(
    profile: PublicProfile,
    errorText: String?,
    onBack: () -> Unit,
    onSubmit: (String) -> Unit
) {
    val s = LocalStrings.current
    var pin by remember(profile.id) { mutableStateOf("") }

    fun appendDigit(d: String) {
        if (pin.length >= 4) return
        val next = pin + d
        pin = next
        if (next.length == 4) onSubmit(next)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 360.dp)
                .fillMaxWidth()
                .background(AniColors.BgSurface, RoundedCornerShape(14.dp))
                .border(1.dp, AniColors.BorderStrong, RoundedCornerShape(14.dp))
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            AvatarCircle(avatar = profile.avatar, name = profile.name, isAdmin = profile.isAdmin, size = 84.dp)
            Text("${s.enterPinFor} ${profile.name}", color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 17.sp, textAlign = TextAlign.Center)
            if (profile.usingDefaultPin && profile.isAdmin) {
                StatusPill(s.defaultPinHint, AniColors.BadgeWarn)
            }
            if (!errorText.isNullOrBlank()) {
                Text(errorText, color = AniColors.ErrorText, fontSize = 12.5.sp, textAlign = TextAlign.Center)
            }

            // 4-dot PIN fill indicator
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.padding(vertical = 6.dp)) {
                repeat(4) { idx ->
                    val filled = idx < pin.length
                    Box(
                        modifier = Modifier
                            .size(16.dp)
                            .clip(CircleShape)
                            .background(if (filled) AniColors.Accent else AniColors.BgElevated)
                            .border(1.5.dp, if (filled) AniColors.AccentHover else AniColors.BorderStrong, CircleShape)
                    )
                }
            }

            // On-screen numeric keypad
            val rows = listOf(
                listOf("1", "2", "3"),
                listOf("4", "5", "6"),
                listOf("7", "8", "9"),
                listOf("CLR", "0", "DEL")
            )
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                for (row in rows) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        for (key in row) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(54.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(AniColors.BgElevated)
                                    .border(1.dp, AniColors.BorderSubtle, RoundedCornerShape(10.dp))
                                    .clickable {
                                        when (key) {
                                            "CLR" -> pin = ""
                                            "DEL" -> if (pin.isNotEmpty()) pin = pin.dropLast(1)
                                            else -> appendDigit(key)
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                when (key) {
                                    "CLR" -> Text(s.clear, color = AniColors.TextSecondary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    "DEL" -> Icon(Icons.AutoMirrored.Filled.Backspace, null, tint = AniColors.TextPrimary, modifier = Modifier.size(20.dp))
                                    else -> Text(key, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 22.sp)
                                }
                            }
                        }
                    }
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = onBack, modifier = Modifier.weight(1f)) {
                    Text(s.back, color = AniColors.TextPrimary)
                }
                Button(
                    onClick = { onSubmit(pin) },
                    enabled = pin.length == 4,
                    colors = ButtonDefaults.buttonColors(containerColor = AniColors.Accent),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(s.logIn)
                }
            }
        }
    }
}

@Composable
private fun LoginLoadingOverlay(state: LoginLoadingState) {
    val inf = rememberInfiniteTransition(label = "loginAnim")
    val angle by inf.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing)),
        label = "arc"
    )
    val ripple by inf.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1500, easing = LinearEasing), RepeatMode.Restart),
        label = "ripple"
    )
    val ringColor = if (state.ready) AniColors.BadgeArabic else AniColors.Accent

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(AniColors.BgCanvas),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp),
            modifier = Modifier.padding(32.dp)
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(164.dp)) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val baseR = size.minDimension * 0.34f
                    val maxR = size.minDimension * 0.50f
                    val r1 = baseR + (maxR - baseR) * ripple
                    drawCircle(
                        color = ringColor.copy(alpha = (1f - ripple) * 0.45f),
                        radius = r1,
                        style = Stroke(width = 3.dp.toPx())
                    )
                    val sweep = if (state.ready) 360f else 110f
                    drawArc(
                        color = ringColor,
                        startAngle = angle,
                        sweepAngle = sweep,
                        useCenter = false,
                        style = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round)
                    )
                }
                AvatarCircle(
                    avatar = state.profile.avatar,
                    name = state.profile.name,
                    isAdmin = state.profile.isAdmin,
                    size = 104.dp,
                    borderColor = ringColor
                )
            }
            Text(state.profile.name, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 22.sp)
            Text(state.statusText, color = AniColors.TextSecondary, fontSize = 14.sp, textAlign = TextAlign.Center)
            LinearProgressIndicator(
                color = ringColor,
                trackColor = AniColors.TrackBg,
                modifier = Modifier
                    .width(220.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
            )
        }
    }
}

@Composable
fun aniTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = AniColors.Accent,
    unfocusedBorderColor = AniColors.BorderStrong,
    focusedTextColor = AniColors.TextPrimary,
    unfocusedTextColor = AniColors.TextPrimary,
    focusedContainerColor = AniColors.ExtremeBg,
    unfocusedContainerColor = AniColors.ExtremeBg,
    cursorColor = AniColors.Accent
)
