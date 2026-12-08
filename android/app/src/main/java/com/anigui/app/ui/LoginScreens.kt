package com.anigui.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.anigui.app.data.normalizePinDigits
import com.anigui.app.state.LoginLoadingState
import com.anigui.app.state.UiState
import kotlin.math.pow

@Composable
fun LoginGateScreen(
    ui: UiState,
    onToggleLanguage: () -> Unit,
    onClearError: () -> Unit,
    onSubmitCredentials: (username: String, password: String, rememberMe: Boolean) -> Unit
) {
    val s = LocalStrings.current
    val theme = LocalAppTheme.current
    val glassOn = LocalLiquidGlassEnabled.current

    if (ui.loginLoading != null) {
        LoginLoadingOverlay(ui.loginLoading)
        return
    }

    val entrance = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        entrance.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 900, easing = LinearEasing)
        )
    }

    val t = entrance.value
    val bloomP = easeOutCubic((t / 0.45f).coerceIn(0f, 1f))
    val ringP = ((t - 0.06f) / 0.68f).coerceIn(0f, 1f)
    val cardP = easeOutCubic(((t - 0.08f) / 0.46f).coerceIn(0f, 1f))
    val emblemP = ((t - 0.06f) / 0.44f).coerceIn(0f, 1f)
    val emblemScale = 0.72f + 0.28f * easeOutBack(emblemP)
    val emblemAlpha = easeOutCubic((t / 0.26f).coerceIn(0f, 1f))
    val barP = easeOutCubic(((t - 0.22f) / 0.34f).coerceIn(0f, 1f))
    val sweepP = ((t - 0.30f) / 0.42f).coerceIn(0f, 1f)

    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var rememberMe by remember { mutableStateOf(true) }

    LaunchedEffect(ui.errorToast) {
        if (ui.errorToast == "Invalid username or password.") {
            password = ""
        }
    }

    val canSubmit = !ui.loginBusy && username.trim().isNotEmpty() && password.trim().isNotEmpty()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .screenCanvasBackground()
    ) {
        // Unified launch-style radial hero glow & entrance ring behind the login card
        Canvas(modifier = Modifier.fillMaxSize()) {
            val minDim = size.minDimension
            val center = Offset(size.width * 0.5f, size.height * 0.36f)
            val glowR = minDim * (0.34f + 0.24f * bloomP)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        theme.accentHover.copy(alpha = (if (glassOn) 0.24f else 0.14f) * bloomP),
                        theme.primaryAccent.copy(alpha = (if (glassOn) 0.12f else 0.06f) * bloomP),
                        Color.Transparent
                    ),
                    center = center,
                    radius = glowR.coerceAtLeast(1f)
                ),
                radius = glowR.coerceAtLeast(1f),
                center = center
            )
            if (ringP > 0f && ringP < 1f) {
                val r = 48.dp.toPx() + minDim * 0.28f * easeOutCubic(ringP)
                val a = 0.36f * (1f - ringP).pow(1.4f)
                drawCircle(
                    color = theme.accentHover.copy(alpha = a),
                    radius = r,
                    center = center,
                    style = Stroke(width = 1.6.dp.toPx())
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            // Top Header Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer { alpha = bloomP },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .liquidGlassSurface(
                            tier = GlassTier.Chip,
                            shape = RoundedCornerShape(AniRadii.Pill),
                            solidFill = AniColors.BgSurface,
                            solidBorder = AniColors.BorderSubtle
                        )
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    EmaBrandLogo(size = 24.dp, theme = theme)
                    Spacer(Modifier.width(7.dp))
                    Text("E-MA", color = AniColors.TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 15.5.sp, letterSpacing = 0.8.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusPill(
                        text = if (ui.syncServerUrl.isNotBlank()) s.cloudSync else s.localProfiles,
                        color = if (ui.syncServerUrl.isNotBlank()) AniColors.BadgeArabic else AniColors.TextSecondary
                    )
                    IconButton(
                        onClick = onToggleLanguage,
                        modifier = Modifier
                            .size(36.dp)
                            .liquidGlassSurface(
                                tier = GlassTier.Chip,
                                shape = RoundedCornerShape(AniRadii.Tile),
                                solidFill = AniColors.BgSurface,
                                solidBorder = AniColors.BorderSubtle
                            )
                    ) {
                        Icon(Icons.Rounded.Language, null, tint = AniColors.TextPrimary, modifier = Modifier.size(18.dp))
                    }
                }
            }

            // Centered Private Login Form
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 410.dp)
                        .fillMaxWidth()
                        .offset(y = (16f * (1f - cardP)).dp)
                        .graphicsLayer {
                            alpha = cardP
                            val sCard = 0.96f + 0.04f * cardP
                            scaleX = sCard
                            scaleY = sCard
                        }
                        .liquidGlassSurface(
                            tier = GlassTier.Modal,
                            shape = RoundedCornerShape(AniRadii.Modal),
                            accentBorder = theme.primaryAccent.copy(alpha = if (glassOn) 0.40f else 0.25f),
                            solidFill = AniColors.BgSurface,
                            solidBorder = AniColors.BorderStrong
                        )
                        .padding(horizontal = 24.dp, vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // E-MA Hero Medallion matching Launch Intro
                    EmaHeroMedallion(
                        theme = theme,
                        glassOn = glassOn,
                        size = 76.dp,
                        sweepProgress = sweepP,
                        modifier = Modifier.graphicsLayer {
                            scaleX = emblemScale
                            scaleY = emblemScale
                            alpha = emblemAlpha
                        }
                    )

                    Text(
                        s.signInTitle,
                        color = AniColors.TextPrimary,
                        fontWeight = FontWeight.Black,
                        fontSize = 22.sp,
                        textAlign = TextAlign.Center
                    )

                    // Expanding accent shimmer bar matching Launch Intro
                    Box(
                        modifier = Modifier
                            .width((104f * barP).dp)
                            .height(2.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(
                                Brush.horizontalGradient(
                                    colors = listOf(
                                        Color.Transparent,
                                        theme.accentHover,
                                        Color.Transparent
                                    )
                                )
                            )
                    )

                    Text(
                        s.signInSubtitle,
                        color = AniColors.TextSecondary,
                        fontSize = 12.5.sp,
                        textAlign = TextAlign.Center,
                        lineHeight = 18.sp
                    )

                    Spacer(Modifier.height(2.dp))

                    val fieldShape = RoundedCornerShape(AniRadii.Card)

                    // Username input
                    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(s.usernameLabel, color = AniColors.TextSecondary, fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp)
                        OutlinedTextField(
                            value = username,
                            onValueChange = {
                                username = it
                                if (!ui.errorToast.isNullOrBlank()) onClearError()
                            },
                            placeholder = { Text(s.usernameHint, color = AniColors.TextMuted, fontSize = 13.sp) },
                            leadingIcon = { Icon(Icons.Rounded.Person, null, tint = AniColors.AccentHover, modifier = Modifier.size(19.dp)) },
                            singleLine = true,
                            shape = fieldShape,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                            colors = aniTextFieldColors(),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    // Password input with Show/Hide toggle icon (preserving KeyboardType.NumberPassword)
                    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(s.passwordLabel, color = AniColors.TextSecondary, fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp)
                        OutlinedTextField(
                            value = password,
                            onValueChange = {
                                password = normalizePinDigits(it)
                                if (!ui.errorToast.isNullOrBlank()) onClearError()
                            },
                            placeholder = { Text(s.passwordHint, color = AniColors.TextMuted, fontSize = 13.sp) },
                            leadingIcon = { Icon(Icons.Rounded.Lock, null, tint = AniColors.AccentHover, modifier = Modifier.size(19.dp)) },
                            trailingIcon = {
                                IconButton(onClick = { showPassword = !showPassword }) {
                                    Icon(
                                        if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                        contentDescription = null,
                                        tint = AniColors.TextSecondary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            },
                            singleLine = true,
                            shape = fieldShape,
                            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.NumberPassword,
                                imeAction = ImeAction.Done
                            ),
                            keyboardActions = KeyboardActions(
                                onDone = {
                                    if (canSubmit) {
                                        onSubmitCredentials(username, password, rememberMe)
                                    }
                                }
                            ),
                            colors = aniTextFieldColors(),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    // Remember Me / Keep me logged in checkbox (checked by default)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(AniRadii.Tile))
                            .clickable { rememberMe = !rememberMe }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = rememberMe,
                            onCheckedChange = { rememberMe = it },
                            colors = CheckboxDefaults.colors(
                                checkedColor = AniColors.Accent,
                                uncheckedColor = AniColors.BorderStrong,
                                checkmarkColor = AniColors.OnAccent
                            )
                        )
                        Text(s.rememberMe, color = AniColors.TextPrimary, fontSize = 13.sp)
                    }

                    // Crisp animated error feedback banner
                    AnimatedVisibility(
                        visible = !ui.errorToast.isNullOrBlank(),
                        enter = fadeIn(tween(180)) + expandVertically(tween(200)),
                        exit = fadeOut(tween(140)) + shrinkVertically(tween(160))
                    ) {
                        val rawErr = ui.errorToast.orEmpty()
                        val localizedErr = when {
                            rawErr == "Invalid username or password." -> s.invalidCredentials
                            rawErr.startsWith("Your session expired") -> s.sessionExpired
                            else -> rawErr
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(AniRadii.Tile))
                                .background(Color(0xFF38141A))
                                .border(1.dp, Color(0xFF991B1B), RoundedCornerShape(AniRadii.Tile))
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = AniColors.ErrorText,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                localizedErr,
                                color = AniColors.ErrorText,
                                fontSize = 12.5.sp,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    // Primary Sign In CTA Button
                    Button(
                        onClick = {
                            onSubmitCredentials(username, password, rememberMe)
                        },
                        enabled = canSubmit,
                        shape = AniButtonShape,
                        contentPadding = PaddingValues(vertical = 12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AniColors.Accent,
                            contentColor = AniColors.OnAccent,
                            disabledContainerColor = AniColors.Accent.copy(alpha = 0.35f),
                            disabledContentColor = AniColors.OnAccent.copy(alpha = 0.65f)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                    ) {
                        if (ui.loginBusy) {
                            CircularProgressIndicator(
                                color = AniColors.OnAccent,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(s.signingIn, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        } else {
                            Text(s.signIn, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LoginLoadingOverlay(state: LoginLoadingState) {
    val theme = LocalAppTheme.current
    val glassOn = LocalLiquidGlassEnabled.current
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
    val entrance = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        entrance.animateTo(1f, tween(durationMillis = 420, easing = LinearEasing))
    }
    val exitAnim = remember { Animatable(0f) }
    LaunchedEffect(state.ready) {
        if (state.ready) {
            kotlinx.coroutines.delay(140L)
            exitAnim.animateTo(1f, tween(durationMillis = 180, easing = LinearEasing))
        }
    }

    val ringColor = if (state.ready) AniColors.BadgeArabic else AniColors.Accent
    val enterEased = easeOutCubic(entrance.value)
    val exitEased = easeOutCubic(exitAnim.value)
    val contentAlpha = (enterEased * (1f - exitEased)).coerceIn(0f, 1f)
    val contentScale = (0.94f + 0.06f * easeOutBack(entrance.value)) * (1f + 0.05f * exitEased)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .screenCanvasBackground(),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val minDim = size.minDimension
            val center = Offset(size.width * 0.5f, size.height * 0.45f)
            val glowR = minDim * (0.28f + 0.24f * enterEased)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        ringColor.copy(alpha = (if (glassOn) 0.28f else 0.18f) * contentAlpha),
                        theme.primaryAccent.copy(alpha = 0.10f * contentAlpha),
                        Color.Transparent
                    ),
                    center = center,
                    radius = glowR.coerceAtLeast(1f)
                ),
                radius = glowR.coerceAtLeast(1f),
                center = center
            )
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier
                .padding(32.dp)
                .graphicsLayer {
                    alpha = contentAlpha
                    scaleX = contentScale
                    scaleY = contentScale
                }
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
            Box(
                modifier = Modifier
                    .width((96f * enterEased).dp)
                    .height(2.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(
                        Brush.horizontalGradient(
                            listOf(Color.Transparent, ringColor, Color.Transparent)
                        )
                    )
            )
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
    unfocusedBorderColor = if (LocalLiquidGlassEnabled.current) Color.White.copy(alpha = 0.20f) else AniColors.BorderStrong,
    focusedTextColor = AniColors.TextPrimary,
    unfocusedTextColor = AniColors.TextPrimary,
    focusedContainerColor = if (LocalLiquidGlassEnabled.current) Color(0x990A0E18) else AniColors.ExtremeBg,
    unfocusedContainerColor = if (LocalLiquidGlassEnabled.current) Color(0x7A0A0E18) else AniColors.ExtremeBg,
    cursorColor = AniColors.Accent
)
