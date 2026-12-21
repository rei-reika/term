package com.example.core.ssh

import com.example.core.database.PortForwardRuleEntity
import com.example.core.database.PortForwardType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

enum class TunnelStatus { STOPPED, CONNECTING, ACTIVE, ERROR }

data class TunnelRuntimeState(
    val ruleId: String,
    val status: TunnelStatus = TunnelStatus.STOPPED,
    val statusMessage: String = "Inactive",
    val startedAt: Long = 0L
)

private data class ActiveTunnelHandle(
    val bundle: ConnectedSshBundle,
    val socksServer: DynamicSocksProxyServer? = null
)

/**
 * Manages Local (-L), Remote (-R), and Dynamic SOCKS5 (-D) port forwarding lifecycles.
 */
class PortForwardManager(
    private val sshEngine: SshClientEngine
) {
    private val activeHandles = ConcurrentHashMap<String, ActiveTunnelHandle>()
    private val _states = MutableStateFlow<Map<String, TunnelRuntimeState>>(emptyMap())
    val states: StateFlow<Map<String, TunnelRuntimeState>> = _states.asStateFlow()

    val activeCount: Int get() = activeHandles.size

    suspend fun startTunnel(rule: PortForwardRuleEntity, resolvedHost: ResolvedHostConfig) {
        if (activeHandles.containsKey(rule.id)) return
        updateState(rule.id, TunnelStatus.CONNECTING, "Connecting to ${resolvedHost.host.hostname}...")

        withContext(Dispatchers.IO) {
            try {
                val bundle = sshEngine.connectSession(resolvedHost)
                try {
                    val socks = when (rule.type) {
                        PortForwardType.LOCAL -> {
                            bundle.targetSession.setPortForwardingL(
                                rule.bindAddress.ifBlank { "127.0.0.1" },
                                rule.localPort,
                                rule.remoteHost,
                                rule.remotePort
                            )
                            null
                        }
                        PortForwardType.REMOTE -> {
                            bundle.targetSession.setPortForwardingR(
                                rule.bindAddress.ifBlank { "127.0.0.1" },
                                rule.remotePort,
                                rule.remoteHost,
                                rule.localPort
                            )
                            null
                        }
                        PortForwardType.DYNAMIC -> {
                            DynamicSocksProxyServer(
                                bindAddress = rule.bindAddress.ifBlank { "127.0.0.1" },
                                localPort = rule.localPort,
                                sshSession = bundle.targetSession
                            ).also { it.start() }
                        }
                    }
                    activeHandles[rule.id] = ActiveTunnelHandle(bundle, socks)
                    val summary = when (rule.type) {
                        PortForwardType.LOCAL -> "${rule.bindAddress}:${rule.localPort} -> ${rule.remoteHost}:${rule.remotePort}"
                        PortForwardType.REMOTE -> "Remote :${rule.remotePort} -> ${rule.remoteHost}:${rule.localPort}"
                        PortForwardType.DYNAMIC -> "SOCKS5 ${rule.bindAddress}:${rule.localPort}"
                    }
                    updateState(rule.id, TunnelStatus.ACTIVE, summary)
                } catch (t: Throwable) {
                    bundle.disconnectAll()
                    throw t
                }
            } catch (t: Throwable) {
                updateState(rule.id, TunnelStatus.ERROR, t.message ?: "Tunnel failed")
            }
        }
    }

    fun stopTunnel(ruleId: String) {
        val handle = activeHandles.remove(ruleId)
        handle?.socksServer?.stop()
        handle?.bundle?.disconnectAll()
        updateState(ruleId, TunnelStatus.STOPPED, "Stopped")
    }

    fun stopAll() {
        activeHandles.keys.toList().forEach { stopTunnel(it) }
    }

    private fun updateState(ruleId: String, status: TunnelStatus, msg: String) {
        _states.update { current ->
            current + (ruleId to TunnelRuntimeState(
                ruleId = ruleId,
                status = status,
                statusMessage = msg,
                startedAt = if (status == TunnelStatus.ACTIVE) System.currentTimeMillis() else 0L
            ))
        }
    }
}
