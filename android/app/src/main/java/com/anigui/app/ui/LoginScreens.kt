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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.anigui.app.state.LoginLoadingState
import com.anigui.app.state.UiState

@Composable
fun LoginGateScreen(
    ui: UiState,
    onToggleLanguage: () -> Unit,
    onClearError: () -> Unit,
    onSubmitCredentials: (username: String, password: String, rememberMe: Boolean) -> Unit
) {
    val s = LocalStrings.current

    if (ui.loginLoading != null) {
        LoginLoadingOverlay(ui.loginLoading)
        return
    }

    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var rememberMe by remember { mutableStateOf(true) }

    val canSubmit = !ui.loginBusy && username.trim().isNotEmpty() && password.trim().isNotEmpty()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AniColors.BgCanvas)
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        // Top Header Bar (no user list, no sync server editor)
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
                    text = if (ui.syncServerUrl.isNotBlank()) s.cloudSync else s.localProfiles,
                    color = if (ui.syncServerUrl.isNotBlank()) AniColors.BadgeArabic else AniColors.TextSecondary
                )
                IconButton(onClick = onToggleLanguage) {
                    Icon(Icons.Default.Language, null, tint = AniColors.TextPrimary)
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
                    .widthIn(max = 400.dp)
                    .fillMaxWidth()
                    .background(AniColors.BgSurface, RoundedCornerShape(14.dp))
                    .border(1.dp, AniColors.BorderStrong, RoundedCornerShape(14.dp))
                    .padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Brand Lock Emblem
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(AniColors.AccentSubtle)
                        .border(1.5.dp, AniColors.Accent, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Lock, null, tint = AniColors.AccentHover, modifier = Modifier.size(30.dp))
                }

                Text(
                    s.signInTitle,
                    color = AniColors.TextPrimary,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 22.sp,
                    textAlign = TextAlign.Center
                )
                Text(
                    s.signInSubtitle,
                    color = AniColors.TextSecondary,
                    fontSize = 12.5.sp,
                    textAlign = TextAlign.Center,
                    lineHeight = 18.sp
                )

                Spacer(Modifier.height(4.dp))

                // Username input
                Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(s.usernameLabel, color = AniColors.TextSecondary, fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp)
                    OutlinedTextField(
                        value = username,
                        onValueChange = {
                            username = it
                            if (!ui.errorToast.isNullOrBlank()) onClearError()
                        },
                        placeholder = { Text(s.usernameHint, color = AniColors.TextMuted, fontSize = 13.sp) },
                        leadingIcon = { Icon(Icons.Default.Person, null, tint = AniColors.TextSecondary, modifier = Modifier.size(19.dp)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        colors = aniTextFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                // Password input with Show/Hide toggle icon
                Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(s.passwordLabel, color = AniColors.TextSecondary, fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp)
                    OutlinedTextField(
                        value = password,
                        onValueChange = {
                            password = it
                            if (!ui.errorToast.isNullOrBlank()) onClearError()
                        },
                        placeholder = { Text(s.passwordHint, color = AniColors.TextMuted, fontSize = 13.sp) },
                        leadingIcon = { Icon(Icons.Default.Lock, null, tint = AniColors.TextSecondary, modifier = Modifier.size(19.dp)) },
                        trailingIcon = {
                            IconButton(onClick = { showPassword = !showPassword }) {
                                Icon(
                                    if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = null,
                                    tint = AniColors.TextSecondary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        },
                        singleLine = true,
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                if (canSubmit) {
                                    onSubmitCredentials(username, password, rememberMe)
                                    password = ""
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
                        .clip(RoundedCornerShape(8.dp))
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
                            checkmarkColor = Color.White
                        )
                    )
                    Text(s.rememberMe, color = AniColors.TextPrimary, fontSize = 13.sp)
                }

                // Generic error message
                if (!ui.errorToast.isNullOrBlank()) {
                    val localizedErr = if (ui.errorToast == "Invalid username or password.") {
                        s.invalidCredentials
                    } else if (ui.errorToast.startsWith("Your session expired")) {
                        s.sessionExpired
                    } else {
                        ui.errorToast
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF38141A))
                            .border(1.dp, Color(0xFF991B1B), RoundedCornerShape(8.dp))
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text(
                            localizedErr,
                            color = AniColors.ErrorText,
                            fontSize = 12.5.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                // Sign In button
                Button(
                    onClick = {
                        onSubmitCredentials(username, password, rememberMe)
                        password = ""
                    },
                    enabled = canSubmit,
                    colors = ButtonDefaults.buttonColors(containerColor = AniColors.Accent),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                ) {
                    if (ui.loginBusy) {
                        CircularProgressIndicator(
                            color = Color.White,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(s.signingIn, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    } else {
                        Text(s.signIn, fontWeight = FontWeight.Bold, fontSize = 14.5.sp)
                    }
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
