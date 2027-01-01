package app.smsorganizer.clean

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** TC-CLEAN-05: the daily work already being queued must not swallow "now". */
@RunWith(RobolectricTestRunner::class)
class AutoCleanRunNowTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun startWorkManager() {
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor(SynchronousExecutor()).build(),
        )
    }

    @Test
    fun `run now queues its own work beside the daily one`() {
        AutoCleanWorker.enqueue(context)

        AutoCleanWorker.enqueueNow(context)

        val now = WorkManager.getInstance(context).getWorkInfosForUniqueWork(AutoCleanWorker.NOW).get()
        assertThat(now).hasSize(1)
        assertThat(now.single().periodicityInfo).isNull()
    }
}
