package com.nuvio.tv.subscription

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Text
import com.nuvio.tv.R

private val MonkBlack = Color(0xFF000000)
private val MonkCharcoal = Color(0xFF1A1A1A)
private val MonkOrange = Color(0xFFF24E1E)
private val MonkOrangeDark = Color(0xFFD93F12)
private val MonkWhite = Color(0xFFFFFFFF)
private val MonkGrayText = Color(0xFFB3B3B3)
private val MonkBorderSubtle = Color(0xFF333333)

@Composable
fun SubscriptionCheckingScreen() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MonkBlack),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            Image(
                painter = painterResource(id = R.drawable.livetv_wordmark_iptv),
                contentDescription = "TheMovieMonk",
                modifier = Modifier.height(64.dp),
                contentScale = ContentScale.Fit
            )
            CircularProgressIndicator(
                color = MonkOrange,
                strokeWidth = 3.dp,
                modifier = Modifier.size(36.dp)
            )
            Text(
                text = "Verifying subscription…",
                color = MonkGrayText,
                fontSize = 15.sp
            )
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun SubscriptionActivationScreen(
    state: SubscriptionState.NeedsActivation,
    onSubmitCode: (String) -> Unit
) {
    var codeInput by rememberSaveable { mutableStateOf("") }
    var inputFocused by remember { mutableStateOf(false) }
    val inputFocusRequester = remember { FocusRequester() }
    val buttonFocusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        runCatching { inputFocusRequester.requestFocus() }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MonkBlack)
            .padding(32.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 540.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MonkCharcoal)
                .border(1.5.dp, MonkOrange.copy(alpha = 0.65f), RoundedCornerShape(16.dp))
                .padding(horizontal = 36.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Image(
                painter = painterResource(id = R.drawable.livetv_wordmark_iptv),
                contentDescription = "TheMovieMonk",
                modifier = Modifier.height(56.dp),
                contentScale = ContentScale.Fit
            )

            Spacer(modifier = Modifier.height(20.dp))

            Text(
                text = "Activate Your Subscription",
                color = MonkWhite,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = "Enter your Access Code (e.g., MONK-001) to unlock TheMovieMonk.",
                color = MonkGrayText,
                fontSize = 14.sp,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(24.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MonkBlack)
                    .border(
                        width = if (inputFocused) 2.5.dp else 1.dp,
                        color = if (inputFocused) MonkOrange else MonkBorderSubtle,
                        shape = RoundedCornerShape(10.dp)
                    )
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                BasicTextField(
                    value = codeInput,
                    onValueChange = { codeInput = it },
                    singleLine = true,
                    enabled = !state.isSubmitting,
                    cursorBrush = SolidColor(MonkOrange),
                    textStyle = TextStyle(
                        color = MonkWhite,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Characters,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            if (!state.isSubmitting) {
                                onSubmitCode(codeInput)
                            }
                        }
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(inputFocusRequester)
                        .onFocusChanged { inputFocused = it.isFocused },
                    decorationBox = { innerTextField ->
                        if (codeInput.isEmpty()) {
                            Text(
                                text = "Access Code (e.g., MONK-001)",
                                color = MonkGrayText.copy(alpha = 0.6f),
                                fontSize = 17.sp
                            )
                        }
                        innerTextField()
                    }
                )
            }

            if (!state.errorMessage.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = state.errorMessage,
                    color = MonkOrange,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center
                )
            }

            Spacer(modifier = Modifier.height(24.dp))

            Button(
                onClick = { onSubmitCode(codeInput) },
                enabled = !state.isSubmitting,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .focusRequester(buttonFocusRequester),
                shape = ButtonDefaults.shape(shape = RoundedCornerShape(10.dp)),
                colors = ButtonDefaults.colors(
                    containerColor = MonkOrange,
                    contentColor = MonkWhite,
                    focusedContainerColor = MonkOrangeDark,
                    focusedContentColor = MonkWhite,
                    pressedContainerColor = MonkOrangeDark,
                    pressedContentColor = MonkWhite
                ),
                border = ButtonDefaults.border(
                    focusedBorder = Border(
                        border = BorderStroke(3.dp, MonkWhite),
                        shape = RoundedCornerShape(10.dp)
                    )
                )
            ) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    if (state.isSubmitting) {
                        CircularProgressIndicator(
                            color = MonkWhite,
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(22.dp)
                        )
                    } else {
                        Text(
                            text = "Activate",
                            color = MonkWhite,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun SubscriptionLockedScreen(
    state: SubscriptionState.Locked,
    onCheckAgain: () -> Unit,
    onEnterNewCode: () -> Unit
) {
    val checkAgainFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        runCatching { checkAgainFocus.requestFocus() }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MonkBlack)
            .padding(32.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 620.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MonkCharcoal)
                .border(2.dp, MonkOrange, RoundedCornerShape(16.dp))
                .padding(horizontal = 40.dp, vertical = 36.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Image(
                painter = painterResource(id = R.drawable.livetv_wordmark_iptv),
                contentDescription = "TheMovieMonk",
                modifier = Modifier.height(52.dp),
                contentScale = ContentScale.Fit
            )

            Spacer(modifier = Modifier.height(22.dp))

            Text(
                text = "Subscription Expired or Disconnected. Contact TheMovieMonk @ID on WhatsApp (+6281311556610) to renew.",
                color = MonkWhite,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                lineHeight = 28.sp
            )

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = "Code: ${state.code}  •  ${state.reason}",
                color = MonkOrange,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(28.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onCheckAgain,
                    enabled = !state.isChecking,
                    modifier = Modifier
                        .height(50.dp)
                        .width(190.dp)
                        .focusRequester(checkAgainFocus),
                    shape = ButtonDefaults.shape(shape = RoundedCornerShape(10.dp)),
                    colors = ButtonDefaults.colors(
                        containerColor = MonkOrange,
                        contentColor = MonkWhite,
                        focusedContainerColor = MonkOrangeDark,
                        focusedContentColor = MonkWhite
                    ),
                    border = ButtonDefaults.border(
                        focusedBorder = Border(
                            border = BorderStroke(3.dp, MonkWhite),
                            shape = RoundedCornerShape(10.dp)
                        )
                    )
                ) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        if (state.isChecking) {
                            CircularProgressIndicator(
                                color = MonkWhite,
                                strokeWidth = 2.5.dp,
                                modifier = Modifier.size(20.dp)
                            )
                        } else {
                            Text(
                                text = "Check Again",
                                color = MonkWhite,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                Button(
                    onClick = onEnterNewCode,
                    enabled = !state.isChecking,
                    modifier = Modifier
                        .height(50.dp)
                        .width(190.dp),
                    shape = ButtonDefaults.shape(shape = RoundedCornerShape(10.dp)),
                    colors = ButtonDefaults.colors(
                        containerColor = MonkBlack,
                        contentColor = MonkWhite,
                        focusedContainerColor = Color(0xFF2B140C),
                        focusedContentColor = MonkWhite
                    ),
                    border = ButtonDefaults.border(
                        border = Border(
                            border = BorderStroke(1.5.dp, MonkBorderSubtle),
                            shape = RoundedCornerShape(10.dp)
                        ),
                        focusedBorder = Border(
                            border = BorderStroke(3.dp, MonkOrange),
                            shape = RoundedCornerShape(10.dp)
                        )
                    )
                ) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = "Enter New Code",
                            color = MonkWhite,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun SubscriptionStatusBadge(
    state: SubscriptionState,
    modifier: Modifier = Modifier
) {
    if (state !is SubscriptionState.Active) return

    val accentColor = if (state.isExpiringSoon) MonkOrange else MonkWhite
    val borderColor = if (state.isExpiringSoon) MonkOrange else MonkBorderSubtle
    val clientName = state.clientName.trim()
    val textShadow = Shadow(
        color = Color.Black.copy(alpha = 0.80f),
        offset = Offset(0f, 2f),
        blurRadius = 6f
    )

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.End
    ) {
        if (clientName.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .widthIn(min = 180.dp, max = 300.dp)
                    .padding(end = 4.dp, bottom = 6.dp)
            ) {
                Text(
                    text = "Welcome,",
                    style = TextStyle(
                        color = Color.White.copy(alpha = 0.78f),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        letterSpacing = 0.4.sp,
                        shadow = textShadow
                    ),
                    maxLines = 1,
                    modifier = Modifier.align(Alignment.Start)
                )
                Text(
                    text = clientName,
                    style = TextStyle(
                        color = MonkWhite,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.2.sp,
                        shadow = textShadow
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End,
                    modifier = Modifier
                        .align(Alignment.End)
                        .padding(start = 28.dp)
                )
            }
        }

        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(MonkCharcoal.copy(alpha = 0.90f))
                .border(1.dp, borderColor, RoundedCornerShape(999.dp))
                .padding(horizontal = 14.dp, vertical = 6.dp)
        ) {
            Text(
                text = "${state.plan} • Exp: ${state.formattedExpiry}",
                color = accentColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
    }
}
