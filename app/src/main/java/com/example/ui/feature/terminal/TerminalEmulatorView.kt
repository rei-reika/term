package com.example.ui.feature.terminal

import android.content.Context
import android.graphics.Canvas
import android.graphics.Typeface
import android.util.TypedValue
import android.view.KeyEvent
import android.view.MotionEvent
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.res.ResourcesCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.core.terminal.ManagedTerminalTab
import com.example.core.terminal.TerminalColorScheme
import com.example.ui.theme.JetBrainsMono
import com.termux.terminal.TerminalSession
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient

/**
 * Defensive FrameLayout container hosting the final Termux TerminalView.
 * Guards child layout/draw against ArithmeticException (zero font metrics) or
 * UnsatisfiedLinkError (native libtermux PTY failure) and triggers graceful fallback.
 */
private class SafeTermuxContainer(
    context: Context,
    val terminalView: TerminalView,
    private val onNativeError: (Throwable) -> Unit
) : FrameLayout(context) {

    init {
        addView(
            terminalView,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        )
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        if (right <= left || bottom <= top) return
        try {
            super.onLayout(changed, left, top, right, bottom)
        } catch (t: Throwable) {
            onNativeError(t)
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        try {
            super.dispatchDraw(canvas)
        } catch (t: Throwable) {
            onNativeError(t)
        }
    }
}

/**
 * Renders a ManagedTerminalTab using:
 * 1) Termux native TerminalView when backed by a native Termux TerminalSession (Local PTY)
 * 2) Termux TerminalEmulator transcript buffer rendered with selected color scheme & JetBrains Mono
 *    when backed by live SSH / Telnet / fallback streams, with interactive IME input and dynamic PTY resize.
 */
@Composable
fun TerminalPaneContent(
    tab: ManagedTerminalTab,
    scheme: TerminalColorScheme,
    fontSizeSp: Int,
    ctrlArmed: Boolean,
    altArmed: Boolean,
    onConsumeModifiers: () -> Unit,
    onSendInput: (String) -> Unit,
    onFallbackToProcess: (ManagedTerminalTab) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val useNativeView by tab.useNativeView.collectAsStateWithLifecycle()
    val nativeSession = tab.localTermuxSession
    if (useNativeView && nativeSession != null) {
        NativeTermuxView(
            session = nativeSession,
            scheme = scheme,
            fontSizeSp = fontSizeSp,
            ctrlArmed = ctrlArmed,
            altArmed = altArmed,
            onConsumeModifiers = onConsumeModifiers,
            onNativeError = { onFallbackToProcess(tab) },
            modifier = modifier
        )
    } else {
        RemoteTermuxEmulatorView(
            tab = tab,
            scheme = scheme,
            fontSizeSp = fontSizeSp,
            ctrlArmed = ctrlArmed,
            altArmed = altArmed,
            onConsumeModifiers = onConsumeModifiers,
            onSendInput = onSendInput,
            modifier = modifier
        )
    }
}

@Composable
private fun NativeTermuxView(
    session: TerminalSession,
    scheme: TerminalColorScheme,
    fontSizeSp: Int,
    ctrlArmed: Boolean,
    altArmed: Boolean,
    onConsumeModifiers: () -> Unit,
    onNativeError: () -> Unit,
    modifier: Modifier = Modifier
) {
    val currentCtrl by rememberUpdatedState(ctrlArmed)
    val currentAlt by rememberUpdatedState(altArmed)
    val currentConsume by rememberUpdatedState(onConsumeModifiers)
    val currentOnError by rememberUpdatedState(onNativeError)

    AndroidView(
        modifier = modifier.background(scheme.background),
        factory = { ctx ->
            val textPx = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP,
                fontSizeSp.toFloat(),
                ctx.resources.displayMetrics
            ).toInt().coerceAtLeast(24)

            val termView = TerminalView(ctx, null).apply {
                setBackgroundColor(scheme.background.toArgb())
                val tf = runCatching { ResourcesCompat.getFont(ctx, R.font.jetbrains_mono) }.getOrNull()
                    ?: Typeface.MONOSPACE
                setTypeface(tf)
                setTextSize(textPx)
                isFocusable = true
                isFocusableInTouchMode = true
                setTerminalViewClient(object : TerminalViewClient {
                    override fun onScale(scale: Float): Float = scale.coerceIn(0.6f, 2.0f)
                    override fun onSingleTapUp(e: MotionEvent?) {
                        requestFocus()
                    }
                    override fun shouldBackButtonBeMappedToEscape(): Boolean = false
                    override fun shouldEnforceCharBasedInput(): Boolean = true
                    override fun shouldUseCtrlSpaceWorkaround(): Boolean = false
                    override fun isTerminalViewSelected(): Boolean = true
                    override fun copyModeChanged(copyMode: Boolean) = Unit
                    override fun onKeyDown(keyCode: Int, e: KeyEvent?, session: TerminalSession?): Boolean = false
                    override fun onKeyUp(keyCode: Int, e: KeyEvent?): Boolean = false
                    override fun onLongPress(event: MotionEvent?): Boolean = false
                    override fun readControlKey(): Boolean = currentCtrl.also { if (it) currentConsume() }
                    override fun readAltKey(): Boolean = currentAlt.also { if (it) currentConsume() }
                    override fun readShiftKey(): Boolean = false
                    override fun readFnKey(): Boolean = false
                    override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession?): Boolean = false
                    override fun onEmulatorSet() = Unit
                    override fun logError(tag: String?, message: String?) = Unit
                    override fun logWarn(tag: String?, message: String?) = Unit
                    override fun logInfo(tag: String?, message: String?) = Unit
                    override fun logDebug(tag: String?, message: String?) = Unit
                    override fun logVerbose(tag: String?, message: String?) = Unit
                    override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) = Unit
                    override fun logStackTrace(tag: String?, e: Exception?) = Unit
                })
                attachSession(session)
            }
            SafeTermuxContainer(ctx, termView) {
                currentOnError()
            }
        },
        update = { container ->
            val view = container.terminalView
            val textPx = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP,
                fontSizeSp.toFloat(),
                view.resources.displayMetrics
            ).toInt().coerceAtLeast(24)
            view.setBackgroundColor(scheme.background.toArgb())
            view.setTextSize(textPx)
            if (view.currentSession !== session) {
                view.attachSession(session)
            }
            runCatching { view.onScreenUpdated() }
        }
    )
}

@Composable
private fun RemoteTermuxEmulatorView(
    tab: ManagedTerminalTab,
    scheme: TerminalColorScheme,
    fontSizeSp: Int,
    ctrlArmed: Boolean,
    altArmed: Boolean,
    onConsumeModifiers: () -> Unit,
    onSendInput: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val revision by tab.revision.collectAsStateWithLifecycle()
    val scrollState = rememberScrollState()
    val density = LocalDensity.current
    var commandDraft by remember(tab.id) { mutableStateOf("") }

    val screenText = remember(tab.id, revision) {
        val emu = tab.remoteEmulator
        if (emu != null) {
            synchronized(emu) {
                runCatching { emu.screen.transcriptTextWithFullLinesJoined }
                    .getOrElse { tab.snapshotLog() }
            }
        } else {
            tab.snapshotLog()
        }
    }

    LaunchedEffect(revision) {
        scrollState.animateScrollTo(scrollState.maxValue)
    }

    Column(
        modifier = modifier
            .background(scheme.background)
            .onSizeChanged { size ->
                val charWidthPx = with(density) { (fontSizeSp * 0.62f).sp.toPx() }.coerceAtLeast(8f)
                val lineHeightPx = with(density) { (fontSizeSp * 1.45f).sp.toPx() }.coerceAtLeast(16f)
                val cols = (size.width / charWidthPx).toInt().coerceIn(32, 200)
                val rows = ((size.height - 64) / lineHeightPx).toInt().coerceIn(10, 80)
                tab.resize(cols, rows)
            }
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(scrollState)
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            Text(
                text = screenText.ifEmpty { "Waiting for terminal output..." },
                style = TextStyle(
                    fontFamily = JetBrainsMono,
                    fontSize = fontSizeSp.sp,
                    lineHeight = (fontSizeSp * 1.38f).sp,
                    color = scheme.foreground
                )
            )
        }

        // Interactive terminal input line supporting immediate keystroke / command sending + Ctrl/Alt
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(scheme.background.copy(alpha = 0.92f))
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = when {
                    ctrlArmed -> "CTRL>"
                    altArmed -> "ALT>"
                    else -> "❯"
                },
                style = TextStyle(
                    fontFamily = JetBrainsMono,
                    fontSize = fontSizeSp.sp,
                    color = scheme.cursor
                )
            )
            BasicTextField(
                value = commandDraft,
                onValueChange = { next ->
                    if (ctrlArmed && next.length == 1) {
                        val ch = next[0].uppercaseChar()
                        val ctrlCode = (ch.code - 64).coerceIn(1, 26)
                        onSendInput(ctrlCode.toChar().toString())
                        onConsumeModifiers()
                        commandDraft = ""
                    } else if (altArmed && next.length == 1) {
                        onSendInput("\u001b$next")
                        onConsumeModifiers()
                        commandDraft = ""
                    } else {
                        commandDraft = next
                        tab.currentLineBuffer.clear()
                        tab.currentLineBuffer.append(next)
                    }
                },
                singleLine = true,
                textStyle = TextStyle(
                    fontFamily = JetBrainsMono,
                    fontSize = fontSizeSp.sp,
                    color = scheme.foreground
                ),
                cursorBrush = SolidColor(scheme.cursor),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(
                    onSend = {
                        onSendInput("$commandDraft\n")
                        commandDraft = ""
                    }
                ),
                decorationBox = { inner ->
                    if (commandDraft.isEmpty()) {
                        Text(
                            text = "Type command & press Enter...",
                            style = TextStyle(
                                fontFamily = JetBrainsMono,
                                fontSize = fontSizeSp.sp,
                                color = scheme.foreground.copy(alpha = 0.42f)
                            )
                        )
                    }
                    inner()
                },
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "SEND",
                style = MaterialTheme.typography.labelMedium,
                color = scheme.cursor,
                modifier = Modifier
                    .clickable {
                        onSendInput("$commandDraft\n")
                        commandDraft = ""
                    }
                    .padding(horizontal = 8.dp, vertical = 10.dp)
            )
        }
    }
}
