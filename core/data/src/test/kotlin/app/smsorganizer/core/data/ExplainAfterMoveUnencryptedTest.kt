package app.smsorganizer.core.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.smsorganizer.core.database.AppDatabase
import app.smsorganizer.core.database.buildAppDatabase
import app.smsorganizer.core.domain.ExplainCategory
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.CategoryExplanation
import app.smsorganizer.core.model.CategoryExplanation.Basis
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageLabel
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.model.Reason
import app.smsorganizer.core.model.SenderBlockKey
import app.smsorganizer.core.model.SenderBlockKind
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * "Why this category?" after a move (FR-S9, step 2.2d): the reason is the user's
 * own move, not whatever the content rules said before it. On **UNENCRYPTED**
 * Room (docs/07 §3.10), through the real move, the real store and the real use
 * case -- not "true by construction" from a test of each half.
 */
@RunWith(RobolectricTestRunner::class)
class ExplainAfterMoveUnencryptedTest {
    private lateinit var database: AppDatabase
    private lateinit var repository: RoomLabelRepository
    private val hdfc = SenderBlockKey(SenderBlockKind.BRAND, "HDFCBK")
    private val newest = MessageRef(2, MessageKind.SMS)

    @Before
    fun open() {
        database =
            buildAppDatabase(
                ApplicationProvider.getApplicationContext<Context>(),
                name = "test.db",
                openHelperFactory = null,
            )
        repository = RoomLabelRepository({ database }, Dispatchers.Unconfined) { _, _ -> }
    }

    @After
    fun close() = database.close()

    @Test
    fun `after a move the newest message's reason is the user's own, and the category is where it was moved`() =
        runBlocking<Unit> {
            repository.save(label(MessageRef(1, MessageKind.SMS), Category.TRANSACTIONAL, Reason.DLT_SUFFIX), 1)
            repository.save(label(newest, Category.TRANSACTIONAL, Reason.DLT_SUFFIX), 2)
            val explain = ExplainCategory(repository)
            assertThat(explain(newest, isGroup = false).basis).isEqualTo(Basis.DLT_SUFFIX)

            repository.moveSender(hdfc, Category.PROMOTIONAL, now = 10)

            assertThat(explain(newest, isGroup = false))
                .isEqualTo(CategoryExplanation(Category.PROMOTIONAL, Basis.YOUR_CHOICE))
        }

    @Test
    fun `after an undo the reason is what the classifier said before`() =
        runBlocking<Unit> {
            repository.save(label(newest, Category.TRANSACTIONAL, Reason.DLT_SUFFIX), 2)
            val explain = ExplainCategory(repository)

            val move = repository.moveSender(hdfc, Category.PROMOTIONAL, now = 10)
            repository.undoMove(move, now = 11)

            assertThat(explain(newest, isGroup = false))
                .isEqualTo(CategoryExplanation(Category.TRANSACTIONAL, Basis.DLT_SUFFIX))
        }

    private fun label(
        ref: MessageRef,
        category: Category,
        reason: Reason,
    ) = MessageLabel(
        message = ref,
        threadId = 1,
        sender = hdfc,
        classification = Classification(category, reason, 0.9f),
        classifierVersion = 1,
        classifiedAt = 0,
    )
}
