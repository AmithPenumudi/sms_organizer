package app.smsorganizer.core.database

import android.content.Context
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * What [buildAppDatabase] promises, on **UNENCRYPTED** Room (docs/07 §3.10).
 *
 * `ALL_MIGRATIONS` being registered by the builder is *not* observable at
 * version 1 -- there is no migration to run -- so no test here claims it. The
 * first schema change adds a `MigrationTestHelper` test that goes through this
 * builder, and that is what covers it (docs/07 §3.10, survivor B2).
 */
@RunWith(RobolectricTestRunner::class)
class AppDatabaseBuilderTest {
    @Test
    fun `migrations form an unbroken chain from version 1 to the current one`() {
        val steps = ALL_MIGRATIONS.sortedBy { it.startVersion }

        assertThat(steps.map { it.startVersion to it.endVersion })
            .isEqualTo((1 until AppDatabase.VERSION).map { it to it + 1 })
    }

    @Test
    fun `the open-helper factory the caller passes is the one that opens the database`() {
        val created = mutableListOf<String?>()
        val recording =
            SupportSQLiteOpenHelper.Factory { configuration ->
                created += configuration.name
                FrameworkSQLiteOpenHelperFactory().create(configuration)
            }

        val database =
            buildAppDatabase(ApplicationProvider.getApplicationContext<Context>(), "factory-test.db", recording)
        database.openHelper.writableDatabase
        database.close()

        assertThat(created).containsExactly("factory-test.db")
    }
}
