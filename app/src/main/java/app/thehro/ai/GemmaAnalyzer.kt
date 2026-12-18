package app.thehro.ai

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.concurrent.Executors
import org.json.JSONObject

data class GemmaState(val available: Boolean = false, val busy: Boolean = false, val result: String = "", val error: String? = null, val messageScore: Double = 0.0, val latencyMs: Long? = null)

class GemmaAnalyzer(app: Application) : AndroidViewModel(app) {
    private val executor = Executors.newSingleThreadExecutor()
    private val _state = MutableStateFlow(GemmaState())
    val state: StateFlow<GemmaState> = _state.asStateFlow()
    private var engine: Engine? = null
    private var conversation: Conversation? = null

    fun modelFile(): File = File(getApplication<Application>().filesDir, "gemma.litertlm")

    fun load() {
        val file = modelFile()
        if (!file.exists()) {
            _state.value = GemmaState(error = "Model not installed. Copy gemma.litertlm into the app files directory.")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            executor.submit {
                try {
                    val cachePath = getApplication<Application>().cacheDir.absolutePath
                    val instruction = Contents.of("You are Thehro's local message-context analyst. Return compact JSON only with scam_type, pressure_tactics, asks_for, explain_en, explain_hi, explain_ta. Describe evidence and uncertainty; do not declare a sender guilty, assign a probability of fraud, or decide whether to block money.")
                    try {
                        val gpu = Engine(EngineConfig(modelPath = file.absolutePath, backend = Backend.GPU(), cacheDir = cachePath))
                        gpu.initialize()
                        engine = gpu
                        conversation = gpu.createConversation(ConversationConfig(systemInstruction = instruction))
                    } catch (_: Exception) {
                        val cpu = Engine(EngineConfig(modelPath = file.absolutePath, backend = Backend.CPU(), cacheDir = cachePath))
                        cpu.initialize()
                        engine = cpu
                        conversation = cpu.createConversation(ConversationConfig(systemInstruction = instruction))
                    }
                    _state.value = GemmaState(available = true)
                } catch (e: Exception) {
                    _state.value = GemmaState(error = "Gemma could not load: ${e.message ?: "unknown error"}")
                }
            }
        }
    }

    fun analyze(message: String) {
        if (conversation == null || message.isBlank()) return
        _state.value = _state.value.copy(busy = true, result = "", error = null, latencyMs = null)
        executor.submit {
            val started = System.currentTimeMillis()
            try {
                val prompt = "Analyze the supplied message text only. Identify observable pressure tactics and requests, state uncertainty when context is missing, and give a safe verification step. Do not decide whether the sender is a scammer and do not tell the user to pay or transfer money. Output JSON only. MESSAGE:\n$message"
                val chunks = conversation!!.sendMessageAsync(prompt)
                val output = StringBuilder()
                runBlocking { chunks.collect { chunk -> output.append(chunk.toString()) } }
                val raw = output.toString()
                val json = runCatching { JSONObject(raw.substringAfter('{').substringBeforeLast('}').let { "{$it}" }) }.getOrNull()
                val explanation = json?.let(::formatAnalysis) ?: "Gemma returned an unclear response. Treat the local warning signals as clues and verify independently."
                _state.value = _state.value.copy(result = explanation, latencyMs = System.currentTimeMillis() - started)
            } catch (e: Exception) {
                _state.value = _state.value.copy(error = e.message ?: "Gemma analysis failed", latencyMs = System.currentTimeMillis() - started)
            } finally {
                _state.value = _state.value.copy(busy = false)
            }
        }
    }

    private fun formatAnalysis(json: JSONObject): String = buildList {
        value(json, "scam_type")?.takeIf { it.isNotBlank() && !it.equals("none", true) }?.let { add("Pattern: $it") }
        value(json, "pressure_tactics")?.takeIf { it.isNotBlank() }?.let { add("Tactics: $it") }
        value(json, "asks_for")?.takeIf { it.isNotBlank() }?.let { add("Requests: $it") }
        value(json, "explain_en")?.takeIf { it.isNotBlank() }?.let { add("Why to pause: $it") }
        value(json, "explain_hi")?.takeIf { it.isNotBlank() }?.let { add("Hindi: $it") }
        value(json, "explain_ta")?.takeIf { it.isNotBlank() }?.let { add("Tamil: $it") }
    }.ifEmpty { listOf("Gemma could not find a clear explanation. Verify independently.") }.joinToString("\n")

    private fun value(json: JSONObject, key: String): String? {
        val item = json.opt(key) ?: return null
        return when (item) {
            is org.json.JSONArray -> (0 until item.length()).mapNotNull { item.optString(it).takeIf(String::isNotBlank) }.joinToString(", ")
            is String -> item
            else -> item.toString()
        }
    }

    override fun onCleared() {
        executor.submit {
            runCatching { conversation?.close() }
            runCatching { engine?.close() }
            executor.shutdown()
        }
    }
}
