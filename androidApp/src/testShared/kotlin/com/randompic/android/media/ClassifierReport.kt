package com.randompic.android.media

import com.randompic.media.ImageNetCategories
import com.randompic.media.PhotoCategory
import kotlin.math.roundToInt

/**
 * One photo of the test corpus (testdata/photos, issue #77) as the phone's classifier saw it.
 * [labelScores] holds the model's score of every label; [failure] the error's class when the photo
 * could not be classified (the import then keeps it, decision D1).
 */
data class CorpusResult(
    val file: String,
    /** The corpus's own category, from expected.json: "document", "landscape"... */
    val corpusCategory: String,
    val labelScores: Map<String, Float>,
    val durationMs: Long?,
    val failure: String? = null
) {
    /** What a player who leaves out this category expects to lose, or null for a photo to keep. */
    val expected: PhotoCategory? get() = ClassifierReport.expectedCategory[corpusCategory]

    /** The summed score of each category's labels, as [ImageNetCategories.categoriesOf] adds them. */
    val categoryScores: Map<PhotoCategory, Float> by lazy {
        labelScores.entries
            .mapNotNull { (label, score) -> ImageNetCategories.byLabel[label]?.let { it to score } }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, scores) -> scores.sum() }
    }

    fun found(minScore: Float): Set<PhotoCategory> = categoryScores.filterValues { it >= minScore }.keys

    fun topLabels(count: Int = 3): List<Pair<String, Float>> =
        labelScores.entries.sortedByDescending { it.value }.take(count).map { it.key to it.value }
}

/** How well one category is found at one threshold. Precision or recall is null over nothing. */
data class CategoryScore(val category: PhotoCategory, val found: Int, val truePositives: Int, val expected: Int) {
    val precision: Double? get() = if (found == 0) null else truePositives.toDouble() / found
    val recall: Double? get() = if (expected == 0) null else truePositives.toDouble() / expected
}

/**
 * The classifier's report on the corpus (issue #79): per photo, the labels and the categories
 * found; per category, precision and recall over a range of thresholds, to choose them from
 * figures. A photo whose classification failed counts as nothing found: the import keeps it.
 */
object ClassifierReport {

    /** The corpus categories a player means by "documents" and "screens"; the others are kept. */
    val expectedCategory: Map<String, PhotoCategory> = mapOf(
        "document" to PhotoCategory.DOCUMENT,
        "receipt" to PhotoCategory.DOCUMENT,
        "whiteboard" to PhotoCategory.DOCUMENT,
        "screenshot" to PhotoCategory.SCREEN
    )

    val thresholds: List<Float> = (1..9).map { it / 10f }

    fun scores(results: List<CorpusResult>, minScore: Float): List<CategoryScore> =
        ImageNetCategories.categories.sortedBy { it.name }.map { category ->
            val found = results.filter { category in it.found(minScore) }
            CategoryScore(
                category,
                found = found.size,
                truePositives = found.count { it.expected == category },
                expected = results.count { it.expected == category }
            )
        }

    fun markdown(results: List<CorpusResult>, device: String): String = buildString {
        val timed = results.mapNotNull { it.durationMs }.sorted()
        appendLine("# Classifier report on the test corpus")
        appendLine()
        appendLine("Device: $device. Photos: ${results.size}, failures: ${results.count { it.failure != null }}.")
        if (timed.isNotEmpty()) {
            appendLine("Time per photo: median ${timed[timed.size / 2]} ms, max ${timed.last()} ms.")
        }
        appendLine("Current threshold: ${ImageNetCategories.DEFAULT_MIN_SCORE}.")
        appendLine()
        appendLine("| Threshold | Category | Found | Right | Expected | Precision | Recall |")
        appendLine("|---|---|---|---|---|---|---|")
        for (threshold in thresholds) {
            for (score in scores(results, threshold)) {
                appendLine("| $threshold | ${score.category.name} | ${score.found} | ${score.truePositives} | ${score.expected} | ${percent(score.precision)} | ${percent(score.recall)} |")
            }
        }
        appendLine()
        appendLine("| Photo | Corpus | Expected | Found | Scores | Top labels | ms |")
        appendLine("|---|---|---|---|---|---|---|")
        for (result in results) {
            val found = result.found(ImageNetCategories.DEFAULT_MIN_SCORE).map { it.name }.sorted().joinToString(" ")
            val scores = result.categoryScores.entries.sortedBy { it.key.name }.joinToString(" ") { "${it.key.name}=${twoDigits(it.value)}" }
            val labels = result.failure ?: result.topLabels().joinToString(", ") { "${it.first} ${twoDigits(it.second)}" }
            appendLine("| ${result.file} | ${result.corpusCategory} | ${result.expected?.name ?: ""} | $found | $scores | $labels | ${result.durationMs ?: ""} |")
        }
    }

    fun json(results: List<CorpusResult>, device: String): String = buildString {
        append("{\"device\":").append(quote(device))
        append(",\"threshold\":").append(ImageNetCategories.DEFAULT_MIN_SCORE)
        append(",\"photos\":[")
        results.forEachIndexed { index, result ->
            if (index > 0) append(',')
            append("{\"file\":").append(quote(result.file))
            append(",\"corpusCategory\":").append(quote(result.corpusCategory))
            append(",\"expected\":").append(result.expected?.let { quote(it.name) } ?: "null")
            append(",\"categoryScores\":{")
            append(result.categoryScores.entries.sortedBy { it.key.name }.joinToString(",") { "${quote(it.key.name)}:${it.value}" })
            append("},\"topLabels\":[")
            append(result.topLabels(5).joinToString(",") { "{\"label\":${quote(it.first)},\"score\":${it.second}}" })
            append("],\"durationMs\":").append(result.durationMs ?: "null")
            append(",\"failure\":").append(result.failure?.let(::quote) ?: "null")
            append('}')
        }
        append("]}")
    }

    private fun percent(value: Double?) = value?.let { "${(it * 100).roundToInt()} %" } ?: "-"

    private fun twoDigits(value: Float) = ((value * 100).roundToInt() / 100.0).toString()

    private fun quote(text: String) = buildString {
        append('"')
        for (char in text) {
            when {
                char == '"' -> append("\\\"")
                char == '\\' -> append("\\\\")
                char < ' ' -> append("\\u").append(char.code.toString(16).padStart(4, '0'))
                else -> append(char)
            }
        }
        append('"')
    }
}
