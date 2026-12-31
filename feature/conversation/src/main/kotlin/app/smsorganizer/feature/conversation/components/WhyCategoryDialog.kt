package app.smsorganizer.feature.conversation.components

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.CategoryExplanation
import app.smsorganizer.core.model.CategoryExplanation.Basis
import app.smsorganizer.feature.conversation.ConversationTestTags
import app.smsorganizer.feature.conversation.R

/**
 * "Why this category?" (FR-S1's answer, step 2.2d): the category this
 * conversation is in and the one signal that put it there, in plain words.
 *
 * A dialog and not a sheet, like [MessageDetailsDialog] and for its reason:
 * a few lines read and dismissed. It names the signal, never the message: no
 * body, address or code is shown or logged (CLAUDE.md).
 */
@Composable
internal fun WhyCategoryDialog(
    explanation: CategoryExplanation,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier.testTag(ConversationTestTags.WHY_DIALOG),
        title = {
            Text(
                stringResource(R.string.conversation_why_title, stringResource(explanation.category.nameRes())),
            )
        },
        text = {
            Column {
                Text(
                    text = stringResource(explanation.basis.reasonRes()),
                    modifier = Modifier.testTag(ConversationTestTags.WHY_REASON),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.conversation_why_close)) }
        },
    )
}

/** The category as the inbox's tab names it. */
internal fun Category.nameRes(): Int =
    when (this) {
        Category.PERSONAL -> R.string.conversation_category_personal
        Category.TRANSACTIONAL -> R.string.conversation_category_transactions
        Category.PROMOTIONAL -> R.string.conversation_category_promotions
    }

/** The words for [this], one string each: a test asserts no two share one. */
internal fun Basis.reasonRes(): Int =
    when (this) {
        Basis.YOUR_CHOICE -> R.string.conversation_why_your_choice
        Basis.CONTACT -> R.string.conversation_why_contact
        Basis.DLT_SUFFIX -> R.string.conversation_why_dlt
        Basis.CONTENT -> R.string.conversation_why_content
        Basis.NUMBER_CONTENT -> R.string.conversation_why_number_content
        Basis.ML -> R.string.conversation_why_ml
        Basis.PHONE_NUMBER -> R.string.conversation_why_phone_number
        Basis.DEFAULT -> R.string.conversation_why_default
        Basis.GROUP -> R.string.conversation_why_group
        Basis.NOT_SORTED_YET -> R.string.conversation_why_not_sorted
        Basis.NOTHING_RECEIVED -> R.string.conversation_why_nothing_received
    }
