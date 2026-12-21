package com.anigui.app.ui

import android.graphics.Typeface
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.anigui.app.data.AppSettings
import java.util.Locale

fun subtitleColorForKey(key: String): Color = when (key.lowercase(Locale.US)) {
    "yellow" -> Color(0xFFFFE066)
    "cyan" -> Color(0xFF67E8F9)
    "green" -> Color(0xFF86EFAC)
    else -> Color.White
}

@Composable
fun SubtitleOverlayText(
    text: String,
    settings: AppSettings,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val typeface = remember(context, settings.subBold) {
        val asset = if (settings.subBold) "fonts/NotoNaskhArabic-Bold.ttf" else "fonts/NotoNaskhArabic-Regular.ttf"
        runCatching { Typeface.createFromAsset(context.assets, asset) }
            .getOrDefault(if (settings.subBold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT)
    }
    val fontFamily = remember(typeface) { FontFamily(typeface) }
    val fillColor = subtitleColorForKey(settings.subTextColor)
    val fontSize = settings.subFontSizeSp.coerceIn(14f, 36f).sp
    val lineHeight = (settings.subFontSizeSp.coerceIn(14f, 36f) * 1.35f).sp

    val containerModifier = if (settings.subBackgroundEnabled) {
        modifier
            .background(
                Color.Black.copy(alpha = settings.subBackgroundAlpha.coerceIn(0.15f, 0.95f)),
                RoundedCornerShape(6.dp)
            )
            .padding(horizontal = 12.dp, vertical = 5.dp)
    } else {
        modifier.padding(horizontal = 6.dp, vertical = 2.dp)
    }

    val displayText = remember(text) {
        text.lines().joinToString("\n") { line ->
            val trimmed = line.trimStart()
            if (trimmed.isNotEmpty() && !trimmed.startsWith("\u200F") && trimmed.any { it in '\u0600'..'\u06FF' }) {
                "\u200F$line"
            } else {
                line
            }
        }
    }

    Box(modifier = containerModifier, contentAlignment = Alignment.Center) {
        if (settings.subOutlineEnabled) {
            Text(
                text = displayText,
                color = Color.Black,
                fontSize = fontSize,
                fontFamily = fontFamily,
                textAlign = TextAlign.Center,
                lineHeight = lineHeight,
                style = TextStyle(
                    textDirection = TextDirection.ContentOrRtl,
                    drawStyle = Stroke(
                        width = (settings.subFontSizeSp * 0.24f).coerceIn(4f, 9f),
                        join = StrokeJoin.Round
                    )
                )
            )
        }
        Text(
            text = displayText,
            color = fillColor,
            fontSize = fontSize,
            fontFamily = fontFamily,
            textAlign = TextAlign.Center,
            lineHeight = lineHeight,
            style = TextStyle(
                textDirection = TextDirection.ContentOrRtl,
                shadow = Shadow(
                    color = Color.Black.copy(alpha = 0.9f),
                    offset = Offset(1.5f, 2.5f),
                    blurRadius = 5f
                )
            )
        )
    }
}

@Composable
fun SubtitleSettingsCard(
    settings: AppSettings,
    onUpdateSettings: (AppSettings) -> Unit,
    modifier: Modifier = Modifier
) {
    val s = LocalStrings.current
    Column(
        modifier = modifier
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
            Icon(Icons.Default.Subtitles, null, tint = AniColors.AccentHover)
            Text(s.subtitleSettings, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        }
        SubtitleSettingsBody(
            settings = settings,
            onUpdateSettings = onUpdateSettings
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SubtitleSettingsBody(
    settings: AppSettings,
    onUpdateSettings: (AppSettings) -> Unit,
    showCaptionToggle: Boolean = false,
    captionsVisible: Boolean = true,
    onToggleCaptions: (() -> Unit)? = null,
    showLiveSync: Boolean = false,
    subDelayMs: Long = 0L,
    onAdjustSubDelay: ((Long) -> Unit)? = null,
    onResetSubDelay: (() -> Unit)? = null,
    onForceAutoTranslate: (() -> Unit)? = null,
    autoTranslateLabel: String? = null
) {
    val s = LocalStrings.current

    // Live Preview Strip (shows exact borderless/outlined appearance over a bright+dark backdrop)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 50.dp, max = 64.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(
                Brush.horizontalGradient(
                    listOf(Color(0xFF1E293B), Color(0xFF475569), Color(0xFF1E293B))
                )
            )
            .border(1.dp, AniColors.BorderSubtle, RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        SubtitleOverlayText(
            text = s.subtitlePreviewSample,
            settings = settings
        )
    }

    if (showCaptionToggle && onToggleCaptions != null) {
        ToggleSettingRow(
            label = s.subtitlesEnabled,
            checked = captionsVisible,
            onCheckedChange = { onToggleCaptions() }
        )
    }

    // Live Caption Sync inside Subtitle Settings sheet (accessible in 1 tap without cluttering Watch page)
    if (showLiveSync && onAdjustSubDelay != null && onResetSubDelay != null) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(AniColors.BgElevated.copy(alpha = 0.65f))
                .border(1.dp, AniColors.BorderSubtle, RoundedCornerShape(10.dp))
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    s.liveCaptionSync,
                    color = AniColors.TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    "%+.2fs".format(Locale.US, subDelayMs / 1000.0),
                    color = if (subDelayMs == 0L) AniColors.BadgeArabic else AniColors.BadgeWarn,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.5.sp
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(
                    "-1.0s" to -1000L,
                    "-0.25s" to -250L,
                    "-0.1s" to -100L
                ).forEach { (label, delta) ->
                    Box(
                        modifier = Modifier
                            .widthIn(min = 52.dp)
                            .liquidGlassSurface(
                                tier = GlassTier.Chip,
                                shape = RoundedCornerShape(8.dp),
                                solidFill = AniColors.BgElevated,
                                solidBorder = AniColors.BorderSubtle
                            )
                            .clickable { onAdjustSubDelay(delta) }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(label, color = AniColors.TextPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
                Box(
                    modifier = Modifier
                        .widthIn(min = 44.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(AniColors.AccentSubtle)
                        .border(1.dp, AniColors.Accent, RoundedCornerShape(8.dp))
                        .clickable { onResetSubDelay() }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("0s", color = AniColors.AccentHover, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
                listOf(
                    "+0.1s" to 100L,
                    "+0.25s" to 250L,
                    "+1.0s" to 1000L
                ).forEach { (label, delta) ->
                    Box(
                        modifier = Modifier
                            .widthIn(min = 52.dp)
                            .liquidGlassSurface(
                                tier = GlassTier.Chip,
                                shape = RoundedCornerShape(8.dp),
                                solidFill = AniColors.BgElevated,
                                solidBorder = AniColors.BorderSubtle
                            )
                            .clickable { onAdjustSubDelay(delta) }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(label, color = AniColors.TextPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
            }
            if (onForceAutoTranslate != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(AniColors.AccentSubtle)
                        .border(1.dp, AniColors.Accent.copy(alpha = 0.65f), RoundedCornerShape(8.dp))
                        .clickable { onForceAutoTranslate() }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        autoTranslateLabel ?: s.useAutoEnAr,
                        color = AniColors.AccentHover,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }

    // Font size
    Column {
        Text(
            "${s.subtitleFontSize}: ${settings.subFontSizeSp.toInt()}sp",
            color = AniColors.TextSecondary,
            fontSize = 12.5.sp
        )
        Slider(
            value = settings.subFontSizeSp.coerceIn(14f, 36f),
            onValueChange = { onUpdateSettings(settings.copy(subFontSizeSp = it)) },
            valueRange = 14f..36f,
            colors = SliderDefaults.colors(thumbColor = AniColors.Accent, activeTrackColor = AniColors.Accent)
        )
    }

    // Text Color Picker
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            s.subtitleTextColor,
            color = AniColors.TextSecondary,
            fontSize = 12.5.sp,
            modifier = Modifier.weight(1f).padding(end = 8.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf("white", "yellow", "cyan", "green").forEach { key ->
                val selected = settings.subTextColor.equals(key, ignoreCase = true)
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(subtitleColorForKey(key))
                        .border(
                            width = if (selected) 3.dp else 1.dp,
                            color = if (selected) AniColors.Accent else AniColors.BorderStrong,
                            shape = CircleShape
                        )
                        .clickable { onUpdateSettings(settings.copy(subTextColor = key)) }
                )
            }
        }
    }

    // Outline, Bold, Background Box toggles
    ToggleSettingRow(
        label = s.subtitleOutline,
        checked = settings.subOutlineEnabled,
        onCheckedChange = { onUpdateSettings(settings.copy(subOutlineEnabled = it)) }
    )
    ToggleSettingRow(
        label = s.subtitleBold,
        checked = settings.subBold,
        onCheckedChange = { onUpdateSettings(settings.copy(subBold = it)) }
    )
    ToggleSettingRow(
        label = s.subtitleBackground,
        checked = settings.subBackgroundEnabled,
        onCheckedChange = { onUpdateSettings(settings.copy(subBackgroundEnabled = it)) }
    )

    if (settings.subBackgroundEnabled) {
        Column {
            Text(
                "${s.subtitleBgOpacity}: ${(settings.subBackgroundAlpha * 100).toInt()}%",
                color = AniColors.TextSecondary,
                fontSize = 12.5.sp
            )
            Slider(
                value = settings.subBackgroundAlpha.coerceIn(0.15f, 0.95f),
                onValueChange = { onUpdateSettings(settings.copy(subBackgroundAlpha = it)) },
                valueRange = 0.15f..0.95f,
                colors = SliderDefaults.colors(thumbColor = AniColors.Accent, activeTrackColor = AniColors.Accent)
            )
        }
    }

    // Bottom Position Margin
    Column {
        Text(
            "${s.subtitlePosition}: ${settings.subBottomMarginDp.toInt()}dp",
            color = AniColors.TextSecondary,
            fontSize = 12.5.sp
        )
        Slider(
            value = settings.subBottomMarginDp.coerceIn(8f, 96f),
            onValueChange = { onUpdateSettings(settings.copy(subBottomMarginDp = it)) },
            valueRange = 8f..96f,
            colors = SliderDefaults.colors(thumbColor = AniColors.Accent, activeTrackColor = AniColors.Accent)
        )
    }

    OutlinedButton(
        shape = AniButtonShape,
        onClick = {
            onUpdateSettings(
                settings.copy(
                    subFontSizeSp = 20f,
                    subBackgroundEnabled = false,
                    subBackgroundAlpha = 0.55f,
                    subTextColor = "white",
                    subOutlineEnabled = true,
                    subBold = true,
                    subBottomMarginDp = 20f
                )
            )
        },
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(s.resetSubtitleDefaults, color = AniColors.TextPrimary, fontSize = 12.sp)
    }
}

@Composable
private fun ToggleSettingRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, color = AniColors.TextPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = AniColors.OnAccent,
                checkedTrackColor = AniColors.Accent
            )
        )
    }
}
