package app.smsorganizer.core.testing

import app.smsorganizer.core.domain.ContactRepository
import app.smsorganizer.core.model.Contact

/**
 * @param saved contacts by the exact address a caller looks up. No number
 *   matching: `PhoneLookup` is the platform's matcher and emulating it here
 *   would test this fake (see `PhoneLookupContactRepositoryTest`).
 * @param numbersByName the numbers each name resolves to, by the exact name a
 *   caller searches for. No name matching either, and for a stronger reason:
 *   the contacts provider does not document whether its filter is a prefix, a
 *   substring or a token, so a fake that chose one would be inventing a platform
 *   behaviour and asserting on it (step 1.6b).
 */
class FakeContactRepository(
    private val saved: Map<String, Contact> = emptyMap(),
    private val numbersByName: Map<String, List<String>> = emptyMap(),
) : ContactRepository {
    /** Every address looked up, in order, so a test can see the lookups. */
    val lookups = mutableListOf<String>()

    /** Every name searched for, in order. */
    val nameSearches = mutableListOf<String>()

    override suspend fun lookup(address: String): Contact? {
        lookups += address
        return saved[address]
    }

    override suspend fun numbersNamed(name: String): List<String> {
        nameSearches += name
        return numbersByName[name].orEmpty()
    }
}
