package app.smsorganizer.core.telephony

import android.content.Context
import android.media.AudioManager
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.time.Duration.Companion.seconds

/**
 * Whether the phone is in a call (FR-S10, TC-CALL-02..04, step 2.3b), read from
 * the audio mode and from nothing else, and **never by polling** (NFR-5).
 *
 * Run on both sides of API 31: from there the platform pushes every change, below
 * it the mode is re-read on `refresh()` (the activity's resume and the user's own
 * touch), and the difference is exactly what is being tested.
 */
@RunWith(RobolectricTestRunner::class)
class AudioModeCallStateRepositoryTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val audio: AudioManager = context.getSystemService(AudioManager::class.java)
    private val repository = AudioModeCallStateRepository(audio)

    @Test
    @Config(sdk = [28, 33])
    fun `a quiet phone is not in a call`() =
        runTest {
            audio.mode = AudioManager.MODE_NORMAL

            repository.inCall.test {
                assertThat(awaitItem()).isFalse()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    @Config(sdk = [28, 33])
    fun `a cellular call is a call`() =
        runTest {
            audio.mode = AudioManager.MODE_IN_CALL

            repository.inCall.test {
                assertThat(awaitItem()).isTrue()
                cancelAndIgnoreRemainingEvents()
            }
        }

    /** TC-CALL-02: an app-based call (WhatsApp, Meet, a UPI helpline's app) is the one the fraud uses. */
    @Test
    @Config(sdk = [28, 33])
    fun `an app-based call is a call`() =
        runTest {
            audio.mode = AudioManager.MODE_IN_COMMUNICATION

            repository.inCall.test {
                assertThat(awaitItem()).isTrue()
                cancelAndIgnoreRemainingEvents()
            }
        }

    /** A ringing phone is not yet a call, and a ringtone or media is not one at all. */
    @Test
    @Config(sdk = [28, 33])
    fun `ringing is not a call`() =
        runTest {
            audio.mode = AudioManager.MODE_RINGTONE

            repository.inCall.test {
                assertThat(awaitItem()).isFalse()
                cancelAndIgnoreRemainingEvents()
            }
        }

    /** TC-CALL-03 below Android 12: the end of a call is noticed when the screen is next touched. */
    @Test
    @Config(sdk = [28])
    fun `below API 31 a call that ends is noticed on refresh`() =
        runTest {
            audio.mode = AudioManager.MODE_IN_CALL

            repository.inCall.test {
                assertThat(awaitItem()).isTrue()

                audio.mode = AudioManager.MODE_NORMAL
                repository.refresh()

                assertThat(awaitItem()).isFalse()
                cancelAndIgnoreRemainingEvents()
            }
        }

    /** NFR-5: no polling. Without a push or a refresh nothing is re-read, however long it waits. */
    @Test
    @Config(sdk = [28])
    fun `below API 31 nothing is re-read until asked`() =
        runTest {
            audio.mode = AudioManager.MODE_IN_CALL

            repository.inCall.test {
                assertThat(awaitItem()).isTrue()

                audio.mode = AudioManager.MODE_NORMAL
                kotlinx.coroutines.delay(60.seconds)

                expectNoEvents()
                cancelAndIgnoreRemainingEvents()
            }
        }

    /** The same on a phone that pushes: the end of the call needs no refresh. */
    @Test
    @Config(sdk = [33])
    fun `from API 31 a call that ends is pushed without a refresh`() =
        runTest {
            audio.mode = AudioManager.MODE_IN_CALL

            repository.inCall.test {
                assertThat(awaitItem()).isTrue()

                audio.mode = AudioManager.MODE_NORMAL

                assertThat(awaitItem()).isFalse()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    @Config(sdk = [28, 33])
    fun `a refresh that changes nothing says nothing`() =
        runTest {
            audio.mode = AudioManager.MODE_NORMAL

            repository.inCall.test {
                assertThat(awaitItem()).isFalse()

                repository.refresh()

                expectNoEvents()
                cancelAndIgnoreRemainingEvents()
            }
        }

    /** An audio service that fails is "no call": a warning that cannot be drawn is better than a crash, and one that is wrong the other way over-warns. */
    @Test
    @Config(sdk = [28, 33])
    fun `an audio service that throws is not a call`() =
        runTest {
            val failing = AudioModeCallStateRepository(audio) { throw IllegalStateException("audio service died") }

            failing.inCall.test {
                assertThat(awaitItem()).isFalse()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    @Config(sdk = [28, 33])
    fun `a phone with no audio service is not in a call`() =
        runTest {
            AudioModeCallStateRepository(audio = null).inCall.test {
                assertThat(awaitItem()).isFalse()
                cancelAndIgnoreRemainingEvents()
            }
        }
}
