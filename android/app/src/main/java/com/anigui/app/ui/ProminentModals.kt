package com.anigui.app.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.anigui.app.BuildConfig
import com.anigui.app.data.AppUpdateInfo
import com.anigui.app.data.BroadcastMessage
import com.anigui.app.state.UiState

@Composable
fun AppUpdateModalDialog(
    info: AppUpdateInfo,
    ui: UiState,
    onUpdateNow: () -> Unit,
    onDismiss: () -> Unit
) {
    val s = LocalStrings.current
    val glassOn = LocalLiquidGlassEnabled.current
    val motionEnabled = LocalLiquidGlassMotionEnabled.current
    val theme = LocalAppTheme.current
    val modalShape = RoundedCornerShape(AniRadii.Modal)
    var entered by remember { mutableStateOf(!motionEnabled) }
    LaunchedEffect(Unit) { entered = true }
    val scale by animateFloatAsState(
        targetValue = if (entered) 1f else 0.94f,
        animationSpec = if (motionEnabled) spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow) else tween(0),
        label = "upd_modal_scale"
    )
    val alpha by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(if (motionEnabled) 180 else 0, easing = FastOutSlowInEasing),
        label = "upd_modal_alpha"
    )

    val changelogLines = remember(info.fullNotes) {
        parseReleaseNotesLines(info.fullNotes)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = (if (glassOn) 0.66f else 0.58f) * alpha))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {
                    if (!info.isMandatory && !ui.updateDownloading) onDismiss()
                }
            )
            .padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 460.dp)
                .fillMaxWidth()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    this.alpha = alpha
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
        ) {
            if (glassOn) {
                FrostedChromeBackdrop(shape = modalShape, modifier = Modifier.matchParentSize())
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlassSurface(
                        tier = GlassTier.Modal,
                        shape = modalShape,
                        accentBorder = theme.primaryAccent.copy(alpha = 0.52f),
                        solidFill = AniColors.BgSurface,
                        solidBorder = AniColors.BorderStrong
                    )
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(theme.primaryAccent.copy(alpha = 0.20f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.SystemUpdate, null, tint = theme.accentHover, modifier = Modifier.size(24.dp))
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            s.updateAvailable,
                            color = AniColors.TextPrimary,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 18.sp
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            StatusPill("v${BuildConfig.VERSION_NAME} → v${info.version}", AniColors.Accent)
                            if (info.assetSize > 0L) {
                                StatusPill(formatModalBytes(info.assetSize), AniColors.TextSecondary)
                            }
                        }
                    }
                }

                HorizontalDivider(color = AniColors.BorderSubtle)

                if (changelogLines.isNotEmpty()) {
                    Text(s.whatsNew, color = AniColors.AccentHover, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 60.dp, max = 230.dp)
                            .liquidGlassSurface(
                                tier = GlassTier.Elevated,
                                shape = RoundedCornerShape(AniRadii.Tile),
                                solidFill = AniColors.BgElevated,
                                solidBorder = AniColors.BorderSubtle
                            )
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        for ((isHeading, text) in changelogLines) {
                            if (isHeading) {
                                Text(
                                    text,
                                    color = AniColors.TextPrimary,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp
                                )
                            } else {
                                Text(
                                    text,
                                    color = AniColors.TextSecondary,
                                    fontSize = 12.5.sp,
                                    lineHeight = 18.sp
                                )
                            }
                        }
                    }
                }

                if (ui.updateDownloading) {
                    val tot = ui.updateTotalBytes.coerceAtLeast(info.assetSize)
                    val frac = if (tot > 0L) (ui.updateDownloadedBytes.toFloat() / tot.toFloat()).coerceIn(0f, 1f) else 0f
                    LinearProgressIndicator(
                        progress = { frac },
                        color = AniColors.AccentHover,
                        trackColor = AniColors.TrackBg,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(7.dp)
                            .clip(RoundedCornerShape(4.dp))
                    )
                    val statusTxt = if (tot > 0L) {
                        "${s.downloadingUpdate} ${(frac * 100).toInt()}% (${formatModalBytes(ui.updateDownloadedBytes)} / ${formatModalBytes(tot)})"
                    } else {
                        s.downloadingUpdate
                    }
                    Text(statusTxt, color = AniColors.AccentHover, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                } else if (!ui.updateError.isNullOrBlank()) {
                    Text(ui.updateError, color = AniColors.ErrorText, fontSize = 12.sp)
                }

                if (!ui.updateDownloading) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (!info.isMandatory) {
                            OutlinedButton(
                                shape = AniButtonShape,
                                onClick = onDismiss,
                                modifier = Modifier.weight(1f).height(44.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp)
                            ) {
                                Text(s.updateLater, color = AniColors.TextSecondary, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        Button(
                            shape = AniButtonShape,
                            onClick = onUpdateNow,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AniColors.Accent,
                                contentColor = AniColors.OnAccent
                            ),
                            modifier = Modifier.weight(1.4f).height(44.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp)
                        ) {
                            Text(
                                if (ui.updateError != null) s.retryUpdate else s.updateNow,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun BroadcastModalDialog(
    broadcast: BroadcastMessage,
    onDismiss: () -> Unit
) {
    val s = LocalStrings.current
    val ctx = LocalContext.current
    val glassOn = LocalLiquidGlassEnabled.current
    val motionEnabled = LocalLiquidGlassMotionEnabled.current
    val theme = LocalAppTheme.current
    val modalShape = RoundedCornerShape(AniRadii.Modal)
    var entered by remember { mutableStateOf(!motionEnabled) }
    LaunchedEffect(Unit) { entered = true }
    val scale by animateFloatAsState(
        targetValue = if (entered) 1f else 0.94f,
        animationSpec = if (motionEnabled) spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow) else tween(0),
        label = "bc_modal_scale"
    )
    val alpha by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(if (motionEnabled) 180 else 0, easing = FastOutSlowInEasing),
        label = "bc_modal_alpha"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = (if (glassOn) 0.66f else 0.58f) * alpha))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            )
            .padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 450.dp)
                .fillMaxWidth()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    this.alpha = alpha
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
        ) {
            if (glassOn) {
                FrostedChromeBackdrop(shape = modalShape, modifier = Modifier.matchParentSize())
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlassSurface(
                        tier = GlassTier.Modal,
                        shape = modalShape,
                        accentBorder = theme.primaryAccent.copy(alpha = 0.52f),
                        solidFill = AniColors.BgSurface,
                        solidBorder = AniColors.BorderStrong
                    )
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(theme.primaryAccent.copy(alpha = 0.20f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.Campaign, null, tint = theme.accentHover, modifier = Modifier.size(24.dp))
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        StatusPill(s.announcement, AniColors.Accent)
                        Text(
                            broadcast.title,
                            color = AniColors.TextPrimary,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 18.sp
                        )
                    }
                }

                HorizontalDivider(color = AniColors.BorderSubtle)

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        broadcast.body,
                        color = AniColors.TextSecondary,
                        fontSize = 13.5.sp,
                        lineHeight = 20.sp
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val actionUrl = broadcast.actionUrl
                    if (!actionUrl.isNullOrBlank()) {
                        OutlinedButton(
                            shape = AniButtonShape,
                            onClick = {
                                runCatching {
                                    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(actionUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                }
                            },
                            modifier = Modifier.weight(1f).height(44.dp)
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, tint = AniColors.AccentHover, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text(
                                broadcast.actionLabel ?: "Open",
                                color = AniColors.TextPrimary,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                        }
                    }
                    Button(
                        shape = AniButtonShape,
                        onClick = onDismiss,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AniColors.Accent,
                            contentColor = AniColors.OnAccent
                        ),
                        modifier = Modifier.weight(1f).height(44.dp)
                    ) {
                        Text(s.gotIt, fontWeight = FontWeight.ExtraBold)
                    }
                }
            }
        }
    }
}

private fun parseReleaseNotesLines(raw: String): List<Pair<Boolean, String>> {
    if (raw.isBlank()) return emptyList()
    val out = mutableListOf<Pair<Boolean, String>>()
    for (line in raw.lineSequence()) {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) continue
        if (trimmed.startsWith("#")) {
            val clean = trimmed.trimStart('#', ' ')
            if (clean.isNotEmpty()) out.add(true to clean)
        } else if (trimmed.startsWith("- ") || trimmed.startsWith("* ")) {
            out.add(false to "• ${trimmed.substring(2).trim()}")
        } else {
            out.add(false to trimmed)
        }
    }
    return out
}

private fun formatModalBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val mb = bytes.toDouble() / (1024.0 * 1024.0)
    return if (mb >= 1024.0) "%.2f GB".format(java.util.Locale.US, mb / 1024.0)
    else "%.1f MB".format(java.util.Locale.US, mb)
}
