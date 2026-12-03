package app.smsorganizer.core.classifier

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The keyword lists and bonus weights behind content scoring (docs/05-classification.md §6).
 *
 * They live in `keywords.json` rather than in Kotlin source so that phase 4 can
 * replace them from a signed rule pack without shipping an app release.
 *
 * All entries are lower case; [Classifier] lower-cases the message body once and
 * then matches by substring.
 */
@Serializable
internal data class Keywords(
    val version: Int,
    val promotionalStrong: List<String>,
    val promotional: List<String>,
    val transactional: List<String>,
    val amountNextToMoneyVerbBonus: Int,
    val maskedAccountBonus: Int,
) {
    companion object {
        /**
         * Parsed once. [Classifier.classify] runs for every message in the inbox,
         * so re-reading the resource per call would dominate its time budget (NFR-4).
         */
        val DEFAULT: Keywords by lazy { load() }

        /** `keywords.json` carries `_comment` keys that explain the lists to a human. */
        private val json = Json { ignoreUnknownKeys = true }

        private fun load(): Keywords {
            val stream =
                requireNotNull(Keywords::class.java.getResourceAsStream(RESOURCE)) {
                    "$RESOURCE is missing from core:classifier resources"
                }
            val text = stream.use { it.readBytes().decodeToString() }
            return json.decodeFromString(text)
        }

        private const val RESOURCE = "/keywords.json"
    }
}
