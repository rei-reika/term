package com.example.ui.feature.terminal

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.terminal.AutocompleteEngine
import com.example.core.terminal.ManagedTerminalTab
import com.example.core.terminal.SessionConnectionState
import com.example.core.terminal.SuggestionSource
import com.example.core.terminal.TerminalColorSchemes
import com.example.ui.TermVaultViewModel
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.JetBrainsMono

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TerminalWorkspaceScreen(
    viewModel: TermVaultViewModel,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)

    val workspace by viewModel.workspaceState.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val snippets by viewModel.snippets.collectAsStateWithLifecycle()
    val history by viewModel.commandHistory.collectAsStateWithLifecycle()

    var ctrlArmed by remember { mutableStateOf(false) }
    var altArmed by remember { mutableStateOf(false) }
    var showSidePanel by remember { mutableStateOf(false) }
    var showSaveWorkspaceDialog by remember { mutableStateOf(false) }

    val activeTab = workspace.tabs.firstOrNull { it.id == workspace.activeTabId }
    val secondaryTab = workspace.tabs.firstOrNull { it.id == workspace.secondaryTabId }
    val activeScheme = TerminalColorSchemes.byId(settings.terminalThemeId)

    val liveInput by (activeTab?.liveInputLine ?: remember { kotlinx.coroutines.flow.MutableStateFlow("") })
        .collectAsStateWithLifecycle()
    val remotePaths by (activeTab?.remotePaths ?: remember { kotlinx.coroutines.flow.MutableStateFlow(emptyList()) })
        .collectAsStateWithLifecycle()

    val suggestions = remember(liveInput, snippets, history, remotePaths, settings.autocompleteEnabled) {
        if (!settings.autocompleteEnabled || liveInput.isBlank()) {
            emptyList()
        } else {
            AutocompleteEngine.suggest(liveInput, snippets, history, remotePaths)
        }
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .statusBarsPadding()
            ) {
                // Action toolbar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("terminal_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to Vault")
                    }
                    Text(
                        text = activeTab?.title ?: "Terminal",
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = { viewModel.terminalManager.toggleSplitView() },
                        enabled = workspace.tabs.size >= 2,
                        modifier = Modifier.testTag("terminal_split_toggle")
                    ) {
                        Icon(
                            Icons.Default.ViewColumn,
                            contentDescription = "Toggle split view",
                            tint = if (workspace.isSplitView) MaterialTheme.colorScheme.primary else LocalContentColor.current
                        )
                    }
                    if (workspace.isSplitView) {
                        IconButton(
                            onClick = { viewModel.terminalManager.toggleBroadcastInput() },
                            modifier = Modifier.testTag("terminal_broadcast_toggle")
                        ) {
                            Icon(
                                Icons.Default.CellTower,
                                contentDescription = "Broadcast input to all split panes",
                                tint = if (workspace.isBroadcastInput) AmberWarning else LocalContentColor.current
                            )
                        }
                    }
                    IconButton(onClick = { showSaveWorkspaceDialog = true }) {
                        Icon(Icons.Default.BookmarkAdd, contentDescription = "Save workspace layout")
                    }
                    IconButton(
                        onClick = { showSidePanel = true },
                        modifier = Modifier.testTag("terminal_side_panel_button")
                    ) {
                        Icon(Icons.Default.Code, contentDescription = "Open snippets and history panel")
                    }
                }

                // Session Tabs Strip
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    workspace.tabs.forEach { tab ->
                        val isSelected = tab.id == workspace.activeTabId
                        val tabState by tab.state.collectAsStateWithLifecycle()
                        SessionTabChip(
                            tab = tab,
                            state = tabState,
                            selected = isSelected,
                            onSelect = { viewModel.terminalManager.selectTab(tab.id) },
                            onClose = { viewModel.closeTerminalTab(tab.id) }
                        )
                    }
                    AssistChip(
                        onClick = { viewModel.openLocalTerminal() },
                        label = { Text("+ Local") },
                        modifier = Modifier.testTag("terminal_new_local_tab")
                    )
                }
            }
        },
        bottomBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .navigationBarsPadding()
            ) {
                // Autocomplete suggestion bar
                if (suggestions.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        suggestions.forEach { item ->
                            SuggestionChip(
                                onClick = {
                                    viewModel.terminalManager.sendInput("${item.insertText}\n")
                                },
                                label = {
                                    Text(
                                        text = "${item.displayTitle} · ${item.source.name.lowercase()}",
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1
                                    )
                                },
                                icon = {
                                    Icon(
                                        imageVector = when (item.source) {
                                            SuggestionSource.SNIPPET -> Icons.Default.Code
                                            SuggestionSource.HISTORY -> Icons.Default.History
                                            SuggestionSource.PATH -> Icons.Default.Folder
                                            SuggestionSource.COMMAND -> Icons.Default.Terminal
                                        },
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            )
                        }
                    }
                }

                // Extra Keys Bar
                ExtraKeysBar(
                    ctrlArmed = ctrlArmed,
                    altArmed = altArmed,
                    onToggleCtrl = { ctrlArmed = !ctrlArmed },
                    onToggleAlt = { altArmed = !altArmed },
                    onSendSequence = { seq ->
                        viewModel.terminalManager.sendInput(seq, recordHistory = false)
                        ctrlArmed = false
                        altArmed = false
                    }
                )
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(activeScheme.background)
        ) {
            if (activeTab == null) {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("No active terminal sessions", style = MaterialTheme.typography.titleMedium)
                    Button(onClick = { viewModel.openLocalTerminal() }) {
                        Text("Open Local Shell")
                    }
                }
            } else if (workspace.isSplitView && secondaryTab != null) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        TerminalPaneContent(
                            tab = activeTab,
                            scheme = activeScheme,
                            fontSizeSp = settings.terminalFontSizeSp,
                            ctrlArmed = ctrlArmed,
                            altArmed = altArmed,
                            onConsumeModifiers = { ctrlArmed = false; altArmed = false },
                            onSendInput = { viewModel.terminalManager.sendInput(it, activeTab.id) },
                            onFallbackToProcess = { viewModel.terminalManager.fallbackLocalTabToProcess(it) },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    HorizontalDivider(thickness = 2.dp, color = MaterialTheme.colorScheme.primary)
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        TerminalPaneContent(
                            tab = secondaryTab,
                            scheme = activeScheme,
                            fontSizeSp = settings.terminalFontSizeSp,
                            ctrlArmed = ctrlArmed,
                            altArmed = altArmed,
                            onConsumeModifiers = { ctrlArmed = false; altArmed = false },
                            onSendInput = { viewModel.terminalManager.sendInput(it, secondaryTab.id) },
                            onFallbackToProcess = { viewModel.terminalManager.fallbackLocalTabToProcess(it) },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            } else {
                TerminalPaneContent(
                    tab = activeTab,
                    scheme = activeScheme,
                    fontSizeSp = settings.terminalFontSizeSp,
                    ctrlArmed = ctrlArmed,
                    altArmed = altArmed,
                    onConsumeModifiers = { ctrlArmed = false; altArmed = false },
                    onSendInput = { viewModel.terminalManager.sendInput(it, activeTab.id) },
                    onFallbackToProcess = { viewModel.terminalManager.fallbackLocalTabToProcess(it) },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }

    // Side Panel Sheet (Snippets, Command History, Terminal Appearance)
    if (showSidePanel) {
        ModalBottomSheet(onDismissRequest = { showSidePanel = false }) {
            TerminalSidePanelContent(
                viewModel = viewModel,
                onRunCommand = { cmd ->
                    viewModel.terminalManager.sendInput("$cmd\n")
                    showSidePanel = false
                }
            )
        }
    }

    if (showSaveWorkspaceDialog) {
        var name by remember { mutableStateOf("My Workspace") }
        AlertDialog(
            onDismissRequest = { showSaveWorkspaceDialog = false },
            title = { Text("Save Workspace Template") },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Template Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.saveCurrentWorkspaceTemplate(name)
                    showSaveWorkspaceDialog = false
                }) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showSaveWorkspaceDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun SessionTabChip(
    tab: ManagedTerminalTab,
    state: SessionConnectionState,
    selected: Boolean,
    onSelect: () -> Unit,
    onClose: () -> Unit
) {
    val dotColor = when (state) {
        SessionConnectionState.CONNECTED -> MaterialTheme.colorScheme.primary
        SessionConnectionState.CONNECTING -> AmberWarning
        SessionConnectionState.ERROR -> MaterialTheme.colorScheme.error
        SessionConnectionState.DISCONNECTED -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.clickable(onClick = onSelect)
    ) {
        Row(
            modifier = Modifier.padding(start = 10.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(dotColor))
            Text(
                text = tab.title,
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 120.dp)
            )
            IconButton(onClick = onClose) {
                Icon(Icons.Default.Close, contentDescription = "Close tab ${tab.title}", modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun ExtraKeysBar(
    ctrlArmed: Boolean,
    altArmed: Boolean,
    onToggleCtrl: () -> Unit,
    onToggleAlt: () -> Unit,
    onSendSequence: (String) -> Unit
) {
    val keys: List<Pair<String, String>> = listOf(
        "ESC" to "\u001b",
        "TAB" to "\t",
        "CTRL+C" to "\u0003",
        "CTRL+D" to "\u0004",
        "CTRL+L" to "\u000c",
        "↑" to "\u001b[A",
        "↓" to "\u001b[B",
        "←" to "\u001b[D",
        "→" to "\u001b[C",
        "|" to "|",
        "/" to "/",
        "~" to "~",
        "-" to "-",
        "HOME" to "\u001b[H",
        "END" to "\u001b[F"
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        FilterChip(
            selected = ctrlArmed,
            onClick = onToggleCtrl,
            label = { Text("CTRL", style = MaterialTheme.typography.labelMedium) }
        )
        FilterChip(
            selected = altArmed,
            onClick = onToggleAlt,
            label = { Text("ALT", style = MaterialTheme.typography.labelMedium) }
        )
        keys.forEach { (label, seq) ->
            AssistChip(
                onClick = { onSendSequence(seq) },
                label = { Text(label, style = MaterialTheme.typography.labelMedium) }
            )
        }
    }
}

@Composable
private fun TerminalSidePanelContent(
    viewModel: TermVaultViewModel,
    onRunCommand: (String) -> Unit
) {
    val snippets by viewModel.snippets.collectAsStateWithLifecycle()
    val history by viewModel.commandHistory.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    var panelTab by remember { mutableIntStateOf(0) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 320.dp, max = 520.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        SecondaryTabRow(selectedTabIndex = panelTab) {
            Tab(selected = panelTab == 0, onClick = { panelTab = 0 }, text = { Text("Snippets") })
            Tab(selected = panelTab == 1, onClick = { panelTab = 1 }, text = { Text("History") })
            Tab(selected = panelTab == 2, onClick = { panelTab = 2 }, text = { Text("Theme") })
        }
        Spacer(Modifier.height(12.dp))
        when (panelTab) {
            0 -> {
                if (snippets.isEmpty()) {
                    Text(
                        "No snippets saved yet. Add snippets from the Snippets tab.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(snippets, key = { it.id }) { snippet ->
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onRunCommand(snippet.script) }
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text(snippet.label, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        snippet.script,
                                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMono),
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
            1 -> {
                if (history.isEmpty()) {
                    Text(
                        "Commands you execute will appear here for one-tap replay.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(history, key = { it.id }) { item ->
                            ListItem(
                                headlineContent = {
                                    Text(item.command, fontFamily = JetBrainsMono, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                },
                                supportingContent = { Text("Ran ${item.usageCount}x") },
                                trailingContent = { Icon(Icons.Default.PlayArrow, contentDescription = "Run command") },
                                modifier = Modifier.clickable { onRunCommand(item.command) }
                            )
                        }
                    }
                }
            }
            2 -> {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Font Size: ${settings.terminalFontSizeSp}sp")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = {
                                viewModel.updateSettings { it.copy(terminalFontSizeSp = (it.terminalFontSizeSp - 1).coerceAtLeast(10)) }
                            }) { Text("A-") }
                            OutlinedButton(onClick = {
                                viewModel.updateSettings { it.copy(terminalFontSizeSp = (it.terminalFontSizeSp + 1).coerceAtMost(24)) }
                            }) { Text("A+") }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Autocomplete Suggestions")
                        Switch(
                            checked = settings.autocompleteEnabled,
                            onCheckedChange = { enabled ->
                                viewModel.updateSettings { it.copy(autocompleteEnabled = enabled) }
                            }
                        )
                    }
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(TerminalColorSchemes.all, key = { it.id }) { scheme ->
                            val selected = scheme.id == settings.terminalThemeId
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        viewModel.updateSettings { it.copy(terminalThemeId = scheme.id) }
                                    },
                                colors = CardDefaults.cardColors(containerColor = scheme.background)
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "${scheme.name}  ❯ ls -la",
                                        style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMono),
                                        color = scheme.foreground,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (selected) {
                                        Icon(Icons.Default.CheckCircle, contentDescription = "Selected", tint = scheme.cursor)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}
