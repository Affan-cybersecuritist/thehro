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
                    val instruction = Contents.of("You are Thehro's local scam-message analyst. Return compact JSON only with scam_type, pressure_tactics, asks_for, confidence, explain_en, explain_hi, explain_ta. Never decide whether to block money.")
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
        _state.value = _state.value.copy(busy = true, result = "", error = null)
        executor.submit {
            val started = System.currentTimeMillis()
            try {
                val prompt = "Analyze this message. Output JSON only. MESSAGE:\n$message"
                val chunks = conversation!!.sendMessageAsync(prompt)
                runBlocking { chunks.collect { chunk -> _state.value = _state.value.copy(result = _state.value.result + chunk.toString()) } }
                val raw = _state.value.result
                val json = runCatching { JSONObject(raw.substringAfter('{').substringBeforeLast('}') .let { "{$it}" }) }.getOrNull()
                val confidence = json?.optDouble("confidence", 0.0) ?: heuristicScore(message)
                _state.value = _state.value.copy(messageScore = confidence.coerceIn(0.0, 1.0), latencyMs = System.currentTimeMillis() - started)
            } catch (e: Exception) {
                _state.value = _state.value.copy(error = e.message ?: "Gemma analysis failed", messageScore = heuristicScore(message), latencyMs = System.currentTimeMillis() - started)
            } finally {
                _state.value = _state.value.copy(busy = false)
            }
        }
    }

    private fun heuristicScore(message: String): Double {
        val words = listOf("digital arrest", "do not disconnect", "safe account", "verification account", "transfer", "otp", "install anydesk")
        val hits = words.count { message.contains(it, true) }
        return (hits / 4.0).coerceIn(0.0, 1.0)
    }

    override fun onCleared() {
        executor.submit {
            runCatching { conversation?.close() }
            runCatching { engine?.close() }
            executor.shutdown()
        }
    }
}
