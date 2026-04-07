package org.jetbrains.plugins.template.toolWindow

import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.ActionToolbar
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.impl.ActionButton
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.JBUI
import org.jetbrains.plugins.template.services.ClaudeProcessManager
import java.awt.BorderLayout
import javax.swing.SwingUtilities

class ChatPanel(private val project: Project) : JBPanel<ChatPanel>(BorderLayout()), Disposable {
    private val replyBubble = JBPanel<JBPanel<*>>(BorderLayout())
    private val messageArea = JBTextArea()
    private val inputArea = JBTextArea(3, 0)
    private val statusLabel = JBLabel("")
    private val scrollPane: JBScrollPane
    private val processManager = project.service<ClaudeProcessManager>()

    private val sendAction = object : AnAction("Send", "Send message", AllIcons.Actions.Execute) {
        override fun actionPerformed(e: AnActionEvent) {
            sendMessage()
        }
    }

    private val sendButton = ActionButton(
        sendAction,
        sendAction.templatePresentation.clone(),
        ActionPlaces.UNKNOWN,
        ActionToolbar.DEFAULT_MINIMUM_BUTTON_SIZE
    )

    private val listener = object : ClaudeProcessManager.ClaudeOutputListener {
        override fun onTextChunk(text: String) {
            messageArea.append(text)
            scrollToBottom()
        }

        override fun onResponseComplete() {
            statusLabel.text = ""
            sendButton.isEnabled = true
        }

        override fun onError(message: String) {
            messageArea.append("Error: $message\n")
            statusLabel.text = ""
            sendButton.isEnabled = true
        }
    }

    init {
        border = JBUI.Borders.empty(8)

        // ── Message area ───────────────────────────────────────────────────
        messageArea.isEditable = false
        messageArea.lineWrap = true
        messageArea.wrapStyleWord = true

        scrollPane = JBScrollPane(messageArea)

        // ── Input area ─────────────────────────────────────────────────────
        inputArea.lineWrap = true
        inputArea.wrapStyleWord = true
        inputArea.border = JBUI.Borders.empty(4)

        val inputScroll = JBScrollPane(inputArea)

        // ── Bottom panel ───────────────────────────────────────────────────
        val bottomPanel = JBPanel<JBPanel<*>>(BorderLayout())
        bottomPanel.border = JBUI.Borders.empty(4, 0, 0, 0)
        bottomPanel.add(statusLabel, BorderLayout.NORTH)
        bottomPanel.add(inputScroll, BorderLayout.CENTER)
        bottomPanel.add(sendButton, BorderLayout.EAST)

        // ── Assemble ───────────────────────────────────────────────────────
        add(scrollPane, BorderLayout.CENTER)
        add(bottomPanel, BorderLayout.SOUTH)

        processManager.addListener(listener)
    }

    private fun sendMessage() {
        val text = inputArea.text.trim()
        if (text.isEmpty()) return
        messageArea.append("You: $text\n\n")
        inputArea.text = ""
        statusLabel.text = "Thinking..."
        sendButton.isEnabled = false
        scrollToBottom()
        processManager.sendMessage(text)
    }

    private fun scrollToBottom() {
        SwingUtilities.invokeLater {
            val sb = scrollPane.verticalScrollBar
            sb.value = sb.maximum
        }
    }

    override fun dispose() {
        processManager.removeListener(listener)
    }
}