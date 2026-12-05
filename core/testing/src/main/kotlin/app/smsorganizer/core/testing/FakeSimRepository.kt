package app.smsorganizer.core.testing

import app.smsorganizer.core.domain.SimRepository
import app.smsorganizer.core.model.Sim

/**
 * A phone with whatever SIMs the test says, in the order it says.
 *
 * The default is the empty list, which is what a single-SIM phone with
 * `READ_PHONE_STATE` refused reports, and what every test that does not care
 * about SIMs should see.
 */
class FakeSimRepository(
    var sims: List<Sim> = emptyList(),
) : SimRepository {
    /** How many times the list has been read, so a test can prove it is read once. */
    var reads = 0
        private set

    override suspend fun activeSims(): List<Sim> {
        reads++
        return sims
    }
}
