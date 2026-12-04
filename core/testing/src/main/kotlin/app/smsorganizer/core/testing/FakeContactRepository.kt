package app.smsorganizer.core.testing

import app.smsorganizer.core.domain.ContactRepository
import app.smsorganizer.core.model.Contact

class FakeContactRepository(
    private val saved: Map<String, Contact> = emptyMap(),
) : ContactRepository {
    /** Every address looked up, in order, so a test can see the lookups. */
    val lookups = mutableListOf<String>()

    override suspend fun lookup(address: String): Contact? {
        lookups += address
        return saved[address]
    }
}
