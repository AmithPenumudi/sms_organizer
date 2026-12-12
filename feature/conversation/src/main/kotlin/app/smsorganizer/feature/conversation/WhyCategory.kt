package app.smsorganizer.feature.conversation

import app.smsorganizer.core.model.CategoryExplanation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The open "Why this category?" dialog's answer (step 2.2d), or null while it is
 * closed. Its own class for the reason `MessageSelection` is: it is a piece of
 * state the ViewModel only holds, and the ViewModel is at detekt's function limit.
 */
internal class WhyCategory {
    private val answer = MutableStateFlow<CategoryExplanation?>(null)
    val state: StateFlow<CategoryExplanation?> get() = answer

    fun show(explanation: CategoryExplanation) {
        answer.value = explanation
    }

    fun dismiss() {
        answer.value = null
    }
}
