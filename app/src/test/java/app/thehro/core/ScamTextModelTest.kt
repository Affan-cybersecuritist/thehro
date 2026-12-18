package app.thehro.core

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScamTextModelTest {
    private val modelDir = listOf(File("../models"), File("models")).first { it.exists() }
    private val model = ScamTextModel.parse(File(modelDir, "scam_text_model.tsv").readText())

    @Test
    fun kotlinMatchesPythonOnEveryParityExample() {
        File(modelDir, "scam_text_model_check.tsv").readLines().filter { it.isNotBlank() }.forEach { line ->
            val (expected, text) = line.split('\t', limit = 2)
            assertEquals(text, expected.toDouble(), model.probability(text), 1e-4)
        }
    }

    @Test
    fun paraphrasedScamWithoutRuleWordsIsStillFlagged() {
        val reworded = "Congratulations you are selected for KBC prize of 25 lakh, pay small processing charge to receive"
        assertTrue(MessageHeuristics.analyze(reworded).findings.isEmpty())
        val check = MessageHeuristics.analyze(reworded, model)
        assertTrue(check.findings.contains("Wording closely matches known scam messages"))
    }

    @Test
    fun bankOtpAndFamilyMessagesStayQuiet() {
        listOf(
            "Your OTP for ICICI netbanking is 223344. Do not share it with anyone.",
            "Amma I reached home, will call after dinner",
            "Rs 450 debited from A/c XX1122 to ravikirana@okaxis"
        ).forEach { assertTrue(it, MessageHeuristics.analyze(it, model).score < AutomaticMessageMonitor.ALERT_THRESHOLD) }
    }
}
