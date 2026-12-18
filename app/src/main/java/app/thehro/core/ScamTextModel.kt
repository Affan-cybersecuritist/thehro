package app.thehro.core

import kotlin.math.exp

/** On-phone scam-text model trained by scripts/train_scam_model.py. featurize() must match the Python and JS copies. */
class ScamTextModel(private val bias: Double, private val weights: Map<String, Double>) {
    fun probability(text: String): Double =
        1 / (1 + exp(-(bias + featurize(text).sumOf { weights[it] ?: 0.0 })))

    companion object {
        fun parse(tsv: String): ScamTextModel {
            val lines = tsv.split('\n').filter { it.isNotEmpty() }
            val weights = HashMap<String, Double>(lines.size * 2)
            for (line in lines.drop(1)) {
                val tab = line.lastIndexOf('\t')
                weights[line.substring(0, tab)] = line.substring(tab + 1).toDouble()
            }
            return ScamTextModel(lines.first().toDouble(), weights)
        }

        fun featurize(text: String): Set<String> {
            val t = text.lowercase().replace(Regex("[\\uD800-\\uDFFF]"), "").replace(Regex("[0-9]"), "0")
            val grams = HashSet<String>()
            for (word in t.trim().split(Regex("[ \\t\\n\\r]+"))) {
                if (word.isEmpty()) continue
                val w = " $word "
                for (n in 2..4) for (i in 0..w.length - n) grams.add(w.substring(i, i + n))
            }
            return grams
        }
    }
}
