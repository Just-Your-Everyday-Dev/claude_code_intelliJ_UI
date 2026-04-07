package org.jetbrains.plugins.template.services

import com.google.gson.JsonParser
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.thisLogger
import com.intellij.openapi.project.Project
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

@Service(Service.Level.PROJECT)
class ClaudeProcessManager(private val project: Project) : Disposable {

    // ── Listener interface ────────────────────────────────────────────────

    interface ClaudeOutputListener {
        fun onTextChunk(text: String)
        fun onResponseComplete()
        fun onError(message: String)
    }

    fun addListener(listener: ClaudeOutputListener) { listeners.add(listener) }
    fun removeListener(listener: ClaudeOutputListener) { listeners.remove(listener) }

    // ── State ─────────────────────────────────────────────────────────────

    private var conversationStarted = false
    @Volatile private var activeProcess: Process? = null
    private val listeners = CopyOnWriteArrayList<ClaudeOutputListener>()

    // ── Public API ────────────────────────────────────────────────────────

    fun sendMessage(text: String) {
        ApplicationManager.getApplication().executeOnPooledThread {
            val claudePath = findClaudePath()
            if (claudePath == null) {
                notifyError("'claude' was not found. Install Claude Code CLI and make sure it is on your PATH.")
                return@executeOnPooledThread
            }

            try {
                val command = buildList {
                    add(claudePath)
                    add("--print")
                    add("--verbose")
                    add("--output-format")
                    add("stream-json")
                    if (conversationStarted) add("--continue")
                    add(text)
                }

                thisLogger().info("Running: ${command.joinToString(" ")}")

                val pb = ProcessBuilder(command)
                pb.directory(File(project.basePath ?: System.getProperty("user.home")))
                pb.redirectErrorStream(true)
                pb.redirectInput(File("/dev/null"))
                val process = pb.start()
                activeProcess = process
                conversationStarted = true

                process.inputStream.bufferedReader().use { reader ->
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        handleOutputLine(line!!)
                    }
                }

                val exitCode = process.waitFor()
                if (exitCode == 0) {
                    notifyComplete()
                } else {
                    notifyError("Claude exited with code $exitCode.")
                }

            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
            } catch (e: Exception) {
                thisLogger().warn("Error running claude", e)
                notifyError("Unexpected error: ${e.message}")
            } finally {
                activeProcess = null
            }
        }
    }

    fun resetConversation() {
        activeProcess?.destroyForcibly()
        activeProcess = null
        conversationStarted = false
    }

    // ── Output parsing ────────────────────────────────────────────────────

    private fun handleOutputLine(line: String) {
        if (line.isBlank()) return
        try {
            val obj = JsonParser.parseString(line).asJsonObject
            when (obj.get("type")?.asString) {
                "assistant" -> {
                    val contentArray = obj.getAsJsonObject("message")
                        ?.getAsJsonArray("content") ?: return
                    val sb = StringBuilder()
                    for (elem in contentArray) {
                        val block = elem.asJsonObject
                        if (block.get("type")?.asString == "text") {
                            sb.append(block.get("text")?.asString ?: "")
                        }
                    }
                    if (sb.isNotEmpty()) notifyChunk(sb.toString())
                }
                else -> Unit
            }
        } catch (_: Exception) {
            // Line is not valid JSON (e.g. a shell error message) — surface it raw
            notifyChunk("[raw] $line\n")
        }
    }

    // ── EDT notifications ─────────────────────────────────────────────────

    private fun notifyChunk(text: String) {
        ApplicationManager.getApplication().invokeLater {
            listeners.forEach { it.onTextChunk(text) }
        }
    }

    private fun notifyComplete() {
        ApplicationManager.getApplication().invokeLater {
            listeners.forEach { it.onResponseComplete() }
        }
    }

    private fun notifyError(msg: String) {
        ApplicationManager.getApplication().invokeLater {
            listeners.forEach { it.onError(msg) }
        }
    }

    // ── PATH resolution ───────────────────────────────────────────────────

    private fun findClaudePath(): String? {
        val home = System.getProperty("user.home")
        val candidates = listOf(
            "/usr/local/bin/claude",
            "/opt/homebrew/bin/claude",
            "$home/.local/bin/claude",
            "$home/.npm-global/bin/claude"
        )
        candidates.firstOrNull { File(it).canExecute() }?.let { return it }

        return try {
            ProcessBuilder("which", "claude").start()
                .inputStream.bufferedReader()
                .readLine()?.trim()?.takeIf { it.isNotEmpty() }
        } catch (_: Exception) { null }
    }

    // ── Disposable ────────────────────────────────────────────────────────

    override fun dispose() {
        activeProcess?.destroyForcibly()
    }
}