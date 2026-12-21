package com.example

import android.Manifest
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.TermVaultViewModel
import com.example.ui.components.HostKeyFingerprintDialog
import com.example.ui.components.VaultLockOverlay
import com.example.ui.feature.hosts.HostsScreen
import com.example.ui.feature.keychain.KeychainScreen
import com.example.ui.feature.portforward.PortForwardScreen
import com.example.ui.feature.settings.SettingsScreen
import com.example.ui.feature.sftp.SftpScreen
import com.example.ui.feature.snippets.SnippetsScreen
import com.example.ui.feature.terminal.TerminalWorkspaceScreen
import com.example.ui.theme.TermVaultTheme

enum class VaultDestination(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    HOSTS("hosts", R.string.nav_hosts, Icons.Filled.Dns, Icons.Outlined.Dns),
    KEYCHAIN("keychain", R.string.nav_keychain, Icons.Filled.VpnKey, Icons.Outlined.VpnKey),
    PORT_FORWARD("port_forwarding", R.string.nav_port_forwarding, Icons.Filled.SwapHoriz, Icons.Outlined.SwapHoriz),
    SNIPPETS("snippets", R.string.nav_snippets, Icons.Filled.Code, Icons.Outlined.Code),
    SFTP("sftp", R.string.nav_sftp, Icons.Filled.FolderShared, Icons.Outlined.FolderShared),
    SETTINGS("settings", R.string.nav_settings, Icons.Filled.Settings, Icons.Outlined.Settings)
}

class MainActivity : FragmentActivity() {

    private val viewModel: TermVaultViewModel by viewModels()
    private var lastLockError by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            val settings by viewModel.settings.collectAsStateWithLifecycle()
            val isLocked by viewModel.isVaultLocked.collectAsStateWithLifecycle()
            val pendingHostKey by viewModel.pendingHostKeyChallenge.collectAsStateWithLifecycle()
            val snackbarMessage by viewModel.snackbarMessage.collectAsStateWithLifecycle()

            // Dynamically apply FLAG_SECURE when toggled in Settings
            LaunchedEffect(settings.preventScreenshots) {
                if (settings.preventScreenshots) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }

            // Request Android 13+ notification permission only if not yet granted
            val notifPermLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { }
            LaunchedEffect(Unit) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    val granted = androidx.core.content.ContextCompat.checkSelfPermission(
                        this@MainActivity,
                        Manifest.permission.POST_NOTIFICATIONS
                    ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                    if (!granted) {
                        notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
            }

            TermVaultTheme(darkTheme = settings.darkMode) {
                val snackbarHostState = remember { SnackbarHostState() }
                LaunchedEffect(snackbarMessage) {
                    snackbarMessage?.let { msg ->
                        snackbarHostState.showSnackbar(msg)
                        viewModel.consumeSnackbar()
                    }
                }

                if (isLocked) {
                    VaultLockOverlay(
                        errorMessage = lastLockError,
                        onAuthenticateClick = { triggerBiometricUnlock() }
                    )
                } else {
                    TermVaultAppShell(
                        viewModel = viewModel,
                        snackbarHostState = snackbarHostState
                    )
                }

                pendingHostKey?.let { challenge ->
                    HostKeyFingerprintDialog(
                        event = challenge.event,
                        onDecision = { decision -> viewModel.resolveHostKeyChallenge(decision) }
                    )
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val cfg = viewModel.settings.value
        viewModel.biometricLockManager.onAppForegrounded(
            lockEnabled = cfg.biometricLockEnabled,
            autoLockTimeoutSec = cfg.autoLockTimeoutSec
        )
        if (viewModel.isVaultLocked.value) {
            triggerBiometricUnlock()
        }
    }

    override fun onStop() {
        super.onStop()
        viewModel.biometricLockManager.onAppBackgrounded()
    }

    private fun triggerBiometricUnlock() {
        lastLockError = null
        viewModel.biometricLockManager.authenticate(
            activity = this,
            onSuccess = { lastLockError = null },
            onError = { msg -> lastLockError = msg }
        )
    }
}

@Composable
private fun TermVaultAppShell(
    viewModel: TermVaultViewModel,
    snackbarHostState: SnackbarHostState
) {
    var currentDestination by remember { mutableStateOf(VaultDestination.HOSTS) }
    var inTerminalWorkspace by remember { mutableStateOf(false) }

    if (inTerminalWorkspace) {
        TerminalWorkspaceScreen(
            viewModel = viewModel,
            onBack = { inTerminalWorkspace = false }
        )
        return
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        if (useRail) {
            Row(modifier = Modifier.fillMaxSize()) {
                NavigationRail(
                    containerColor = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.statusBarsPadding().navigationBarsPadding()
                ) {
                    VaultDestination.entries.forEach { dest ->
                        val selected = currentDestination == dest
                        NavigationRailItem(
                            selected = selected,
                            onClick = { currentDestination = dest },
                            icon = {
                                Icon(
                                    if (selected) dest.selectedIcon else dest.unselectedIcon,
                                    contentDescription = stringResource(dest.labelRes)
                                )
                            },
                            label = { Text(stringResource(dest.labelRes), maxLines = 1) },
                            modifier = Modifier.testTag("nav_${dest.route}")
                        )
                    }
                }
                Scaffold(
                    snackbarHost = { SnackbarHost(snackbarHostState) },
                    modifier = Modifier.weight(1f)
                ) { innerPadding ->
                    Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                        VaultDestinationContent(
                            destination = currentDestination,
                            viewModel = viewModel,
                            onOpenTerminal = { inTerminalWorkspace = true },
                            onSwitchToSftp = { currentDestination = VaultDestination.SFTP }
                        )
                    }
                }
            }
        } else {
            Scaffold(
                snackbarHost = { SnackbarHost(snackbarHostState) },
                bottomBar = {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                        VaultDestination.entries.forEach { dest ->
                            val selected = currentDestination == dest
                            NavigationBarItem(
                                selected = selected,
                                onClick = { currentDestination = dest },
                                icon = {
                                    Icon(
                                        if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = stringResource(dest.labelRes)
                                    )
                                },
                                label = {
                                    Text(
                                        text = stringResource(dest.labelRes),
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1
                                    )
                                },
                                alwaysShowLabel = true,
                                modifier = Modifier.testTag("nav_${dest.route}")
                            )
                        }
                    }
                }
            ) { innerPadding ->
                Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                    VaultDestinationContent(
                        destination = currentDestination,
                        viewModel = viewModel,
                        onOpenTerminal = { inTerminalWorkspace = true },
                        onSwitchToSftp = { currentDestination = VaultDestination.SFTP }
                    )
                }
            }
        }
    }
}

@Composable
private fun VaultDestinationContent(
    destination: VaultDestination,
    viewModel: TermVaultViewModel,
    onOpenTerminal: () -> Unit,
    onSwitchToSftp: () -> Unit
) {
    when (destination) {
        VaultDestination.HOSTS -> HostsScreen(
            viewModel = viewModel,
            onOpenTerminalWorkspace = onOpenTerminal,
            onOpenSftpForHost = { host ->
                viewModel.connectSftp(host)
                onSwitchToSftp()
            }
        )
        VaultDestination.KEYCHAIN -> KeychainScreen(viewModel = viewModel)
        VaultDestination.PORT_FORWARD -> PortForwardScreen(viewModel = viewModel)
        VaultDestination.SNIPPETS -> SnippetsScreen(
            viewModel = viewModel,
            onOpenTerminalWorkspace = onOpenTerminal
        )
        VaultDestination.SFTP -> SftpScreen(
            viewModel = viewModel,
            onOpenHostTerminal = { host ->
                viewModel.connectHost(host, onOpenTerminal)
            }
        )
        VaultDestination.SETTINGS -> SettingsScreen(
            viewModel = viewModel,
            onOpenTerminalWorkspace = onOpenTerminal
        )
    }
}
