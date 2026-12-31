package app.smsorganizer.core.domain

import app.smsorganizer.core.model.MmsDownloadRequest
import app.smsorganizer.core.testing.FakeMessageRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/**
 * Asking for a message that is still at the carrier (step 1.5d-ii) -- the
 * display half of TC-MMS-03.
 *
 * Everything interesting is a decision about whether to ask at all: the row may
 * be gone by the time the button is tapped, and the carrier's own expiry may
 * have passed while the thread was open. The asking itself is one call into a
 * port whose only implementation is Android's.
 */
class DownloadWaitingMmsTest {
    private val messages = FakeMessageRepository()
    private val asked = mutableListOf<MmsDownloadRequest>()

    @Test
    fun `the platform is asked with what the row says, not what the screen knew`() =
        runTest {
            messages.waitingRequests[ROW] = request()

            download()(ROW)

            // The url, the SIM and the row id all come out of the provider. The
            // screen passed an id and nothing else, which is the point: it drew
            // its bubble from a read that has already happened.
            assertThat(asked).containsExactly(request())
        }

    @Test
    fun `the recorded failure is forgotten, so the bubble stops saying it failed`() =
        runTest {
            messages.waitingRequests[ROW] = request()

            download()(ROW)

            // The only honest feedback a tap can give: the platform reports the
            // outcome of a fetch and never its progress, so what changes is the
            // row -- which survives rotation and says "failed" again if this
            // attempt fails too.
            assertThat(messages.clearedDownloadFailures).containsExactly(ROW)
        }

    @Test
    fun `the failure is cleared before the platform is asked`() =
        runTest {
            messages.waitingRequests[ROW] = request()
            val order = mutableListOf<String>()
            val fetcher =
                MmsFetcher {
                    order += "ask"
                }

            DownloadWaitingMms(OrderedMessages(messages, order), fetcher) { NOW }(ROW)

            // The other order leaves a bubble that says the last attempt failed
            // while a new one is already running, and a second tap then fetches
            // the same message twice.
            assertThat(order).containsExactly("clear", "ask").inOrder()
        }

    @Test
    fun `a row that is no longer waiting is not fetched`() =
        runTest {
            // Nothing in the map: the download landed and the row was retired,
            // the thread was deleted, or the id now belongs to a message that
            // did arrive. A tap is a tap on something drawn a moment ago, so
            // all three are ordinary.
            download()(ROW)

            assertThat(asked).isEmpty()
            assertThat(messages.clearedDownloadFailures).isEmpty()
        }

    @Test
    fun `a message the carrier has stopped holding is not fetched`() =
        runTest {
            messages.waitingRequests[ROW] = request(expiresAt = NOW - 1)

            download()(ROW)

            // Past `exp` the fetch comes back as an error that would be written
            // on the row as a fresh failure, so the user's mobile data would be
            // spent to learn what the row already said (docs/04 §2).
            assertThat(asked).isEmpty()
            // And the failure stays: it is still true, and clearing it would
            // offer a button that cannot work.
            assertThat(messages.clearedDownloadFailures).isEmpty()
        }

    @Test
    fun `a message that expires this very millisecond is still fetched`() =
        runTest {
            messages.waitingRequests[ROW] = request(expiresAt = NOW)

            download()(ROW)

            // `exp` is when the carrier stops holding it, and the comparison is
            // strict for that reason. An off-by-one here refuses a message the
            // carrier would still have given us.
            assertThat(asked).hasSize(1)
        }

    @Test
    fun `a carrier that named no expiry is always worth asking`() =
        runTest {
            messages.waitingRequests[ROW] = request(expiresAt = null)

            download()(ROW)

            // Null is "the carrier did not say", not "expired at the epoch" --
            // the distinction the row's own read exists to keep (step 1.5d-i).
            assertThat(asked).hasSize(1)
        }

    /** TC-MMS-07: where the device cannot ask, the row is not made to look as if it had. */
    @Test
    fun `a device that cannot fetch asks nothing and forgets no failure`() =
        runTest {
            messages.waitingRequests[ROW] = request()
            val cannot =
                object : MmsFetcher {
                    override fun fetch(request: MmsDownloadRequest) {
                        asked += request
                    }

                    override fun canFetch() = false
                }

            DownloadWaitingMms(messages, cannot) { NOW }(ROW)

            assertThat(asked).isEmpty()
            assertThat(messages.clearedDownloadFailures).isEmpty()
        }

    private fun download() = DownloadWaitingMms(messages, MmsFetcher { asked += it }) { NOW }

    private fun request(expiresAt: Long? = NOW + 86_400_000L) =
        MmsDownloadRequest(
            messageId = ROW,
            contentLocation = MMSC_URL,
            subscriptionId = 2,
            expiresAt = expiresAt,
        )

    /**
     * Records the clear in the same list the fetcher records the ask in, which
     * is the only way to see the order of two calls to different collaborators.
     */
    private class OrderedMessages(
        private val delegate: FakeMessageRepository,
        private val order: MutableList<String>,
    ) : MessageRepository by delegate {
        override suspend fun clearMmsDownloadFailure(messageId: Long) {
            order += "clear"
            delegate.clearMmsDownloadFailure(messageId)
        }
    }

    private companion object {
        const val ROW = 42L
        const val NOW = 1_796_490_000_123L
        const val MMSC_URL = "http://mmsc.example.in/fetch?id=5Cprdz"
    }
}
