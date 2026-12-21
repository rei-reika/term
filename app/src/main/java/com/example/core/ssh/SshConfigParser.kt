package com.example.core.ssh

import com.example.core.database.HostEntity
import com.example.core.database.ProtocolType

data class ParsedSshConfigHost(
    val alias: String,
    val hostName: String,
    val port: Int = 22,
    val user: String = "",
    val proxyJumpAlias: String? = null,
    val forwardAgent: Boolean = false,
    val envVars: Map<String, String> = emptyMap(),
    val tags: List<String> = emptyList()
)

/**
 * Parses OpenSSH ~/.ssh/config files and CSV host lists into TermVault HostEntity records.
 */
object SshConfigParser {

    fun parseOpenSshConfig(configText: String): List<ParsedSshConfigHost> {
        val results = mutableListOf<ParsedSshConfigHost>()
        var currentAlias: String? = null
        var hostName: String? = null
        var port = 22
        var user = ""
        var proxyJump: String? = null
        var forwardAgent = false
        val envVars = mutableMapOf<String, String>()

        fun flush() {
            val alias = currentAlias ?: return
            if (alias == "*" || alias.contains('*') || alias.contains('?')) return
            val resolvedHost = hostName?.takeIf { it.isNotBlank() } ?: alias
            results += ParsedSshConfigHost(
                alias = alias,
                hostName = resolvedHost,
                port = port,
                user = user,
                proxyJumpAlias = proxyJump,
                forwardAgent = forwardAgent,
                envVars = envVars.toMap(),
                tags = listOf("ssh-config")
            )
        }

        configText.lineSequence().forEach { rawLine ->
            val line = rawLine.substringBefore('#').trim()
            if (line.isEmpty()) return@forEach
            val parts = line.split(Regex("[\\s=]+"), limit = 2)
            if (parts.size < 2) return@forEach
            val key = parts[0].lowercase()
            val value = parts[1].trim().removeSurrounding("\"")

            when (key) {
                "host" -> {
                    flush()
                    currentAlias = value.split(Regex("\\s+")).firstOrNull()
                    hostName = null
                    port = 22
                    user = ""
                    proxyJump = null
                    forwardAgent = false
                    envVars.clear()
                }
                "hostname" -> hostName = value
                "port" -> port = value.toIntOrNull()?.coerceIn(1, 65535) ?: 22
                "user" -> user = value
                "proxyjump" -> proxyJump = value
                "forwardagent" -> forwardAgent = value.equals("yes", ignoreCase = true)
                "setenv" -> {
                    value.split(Regex("\\s+")).forEach { pair ->
                        val idx = pair.indexOf('=')
                        if (idx > 0) {
                            envVars[pair.substring(0, idx)] = pair.substring(idx + 1)
                        }
                    }
                }
            }
        }
        flush()
        return results
    }

    fun parseCsvHosts(csvText: String): List<HostEntity> {
        val lines = csvText.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .toList()
        if (lines.isEmpty()) return emptyList()

        val startIndex = if (lines.first().lowercase().contains("hostname")) 1 else 0
        return lines.drop(startIndex).mapNotNull { row ->
            val cols = row.split(',').map { it.trim().removeSurrounding("\"") }
            if (cols.size < 2) return@mapNotNull null
            val label = cols[0].ifBlank { cols[1] }
            val hostname = cols[1]
            if (hostname.isBlank()) return@mapNotNull null
            val port = cols.getOrNull(2)?.toIntOrNull()?.coerceIn(1, 65535) ?: 22
            val username = cols.getOrNull(3).orEmpty()
            val tags = cols.getOrNull(4)
                ?.split(';', '|')
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                .orEmpty() + "csv-import"
            HostEntity(
                label = label,
                hostname = hostname,
                port = port,
                protocol = ProtocolType.SSH,
                username = username,
                tags = tags.distinct()
            )
        }
    }
}
