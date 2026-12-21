package com.example.core.terminal

import com.example.core.database.CommandHistoryEntity
import com.example.core.database.SnippetEntity

enum class SuggestionSource { SNIPPET, HISTORY, COMMAND, PATH }

data class AutocompleteSuggestion(
    val displayTitle: String,
    val insertText: String,
    val description: String,
    val source: SuggestionSource
)

/**
 * Combines saved Snippets, shell Command History, common Unix commands, and remote/local path
 * suggestions into real-time terminal autocomplete proposals.
 */
object AutocompleteEngine {

    private val commonCommands: List<Pair<String, String>> = listOf(
        "ls -la" to "List files with details",
        "cd " to "Change directory",
        "pwd" to "Print working directory",
        "cat " to "Print file contents",
        "tail -f " to "Follow log output",
        "grep -rn " to "Search text recursively",
        "find . -name " to "Find files by name",
        "ps aux" to "List running processes",
        "top" to "Interactive process monitor",
        "df -h" to "Disk space usage",
        "free -h" to "Memory usage summary",
        "systemctl status " to "Inspect systemd service",
        "journalctl -xeu " to "Inspect service logs",
        "docker ps -a" to "List all Docker containers",
        "docker logs -f " to "Follow container logs",
        "kubectl get pods -A" to "List Kubernetes pods",
        "git status" to "Check repository status",
        "ss -tulpn" to "Show listening sockets",
        "chmod 600 " to "Restrict file permissions",
        "tar -czvf " to "Create gzip archive",
        "curl -I " to "Inspect HTTP headers",
        "uptime" to "System uptime & load",
        "uname -a" to "Kernel & OS details",
        "whoami" to "Current user name"
    )

    fun suggest(
        currentInput: String,
        snippets: List<SnippetEntity>,
        history: List<CommandHistoryEntity>,
        remotePaths: List<String> = emptyList(),
        maxResults: Int = 8
    ): List<AutocompleteSuggestion> {
        val query = currentInput.trim()
        if (query.isEmpty()) return emptyList()
        val qLower = query.lowercase()
        val results = mutableListOf<AutocompleteSuggestion>()
        val seen = mutableSetOf<String>()

        // 1. Snippets (match by label OR script content)
        snippets.forEach { snippet ->
            if (snippet.label.lowercase().contains(qLower) ||
                snippet.script.lowercase().contains(qLower)
            ) {
                if (seen.add(snippet.script)) {
                    results += AutocompleteSuggestion(
                        displayTitle = snippet.label,
                        insertText = snippet.script,
                        description = "Snippet",
                        source = SuggestionSource.SNIPPET
                    )
                }
            }
        }

        // 2. Shell Command History
        history.forEach { entry ->
            if (entry.command.lowercase().contains(qLower) && seen.add(entry.command)) {
                results += AutocompleteSuggestion(
                    displayTitle = entry.command,
                    insertText = entry.command,
                    description = "History (${entry.usageCount}x)",
                    source = SuggestionSource.HISTORY
                )
            }
        }

        // 3. Path completions (when typing path tokens)
        val lastToken = query.substringAfterLast(' ')
        if (lastToken.contains('/') || remotePaths.isNotEmpty()) {
            val prefix = query.substring(0, query.length - lastToken.length)
            remotePaths.filter { it.lowercase().contains(lastToken.lowercase()) }
                .take(4)
                .forEach { path ->
                    val candidate = prefix + path
                    if (seen.add(candidate)) {
                        results += AutocompleteSuggestion(
                            displayTitle = path,
                            insertText = candidate,
                            description = "Path",
                            source = SuggestionSource.PATH
                        )
                    }
                }
        }

        // 4. Built-in Unix commands
        commonCommands.forEach { (cmd, desc) ->
            if (cmd.lowercase().startsWith(qLower) && seen.add(cmd)) {
                results += AutocompleteSuggestion(
                    displayTitle = cmd,
                    insertText = cmd,
                    description = desc,
                    source = SuggestionSource.COMMAND
                )
            }
        }

        return results.take(maxResults)
    }
}
