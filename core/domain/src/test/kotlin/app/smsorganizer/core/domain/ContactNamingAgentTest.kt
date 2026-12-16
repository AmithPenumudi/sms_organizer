package app.smsorganizer.core.domain

import app.smsorganizer.core.model.Contact
import app.smsorganizer.core.testing.FakeContactRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/** An RBM agent is called by its name rather than by its address (ADR-0029); invented ids throughout. */
class ContactNamingAgentTest {
    private val agent = "example_bank_ltd_ab12cd34_agent@rbm.goog"

    @Test
    fun `an agent with no saved contact is named from its address`() =
        runTest {
            val names = FakeContactRepository().namesFor(listOf(agent))

            assertThat(names[agent]).isEqualTo("Example Bank Ltd")
        }

    /**
     * The inbox row holds the thread's canonical address, which is the encoded form (ADR-0030): it is named like the
     * plain one.
     */
    @Test
    fun `the encoded form of an agent is named from its decoded address`() =
        runTest {
            val encoded = "mv4gc3lqnrsv6ytbnzvv63dumrpwcyrrgjrwimzul5qwozlooraheytnfztw633h"

            val names = FakeContactRepository().namesFor(listOf(encoded))

            assertThat(names[encoded]).isEqualTo("Example Bank Ltd")
        }

    @Test
    fun `a saved contact outranks the name read from the address`() =
        runTest {
            val names = FakeContactRepository(saved = mapOf(agent to Contact("My Bank"))).namesFor(listOf(agent))

            assertThat(names[agent]).isEqualTo("My Bank")
        }

    @Test
    fun `an address that is not an agent is shown as it always was`() =
        runTest {
            val others = listOf("AX-HDFCBK-T", "someone@example.com", "x@notrbm.goog", "+919876543210")

            val names = FakeContactRepository().namesFor(others)

            for (address in others) assertThat(names[address]).isEqualTo(address)
        }

    @Test
    fun `an agent whose local part has no word is shown by its address, never blank`() =
        runTest {
            val names = FakeContactRepository().namesFor(listOf("_@rbm.goog"))

            assertThat(names["_@rbm.goog"]).isEqualTo("_@rbm.goog")
        }
}
