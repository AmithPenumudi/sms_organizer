package app.smsorganizer.core.data

/**
 * Contact phone [numbers], turned into the `LIKE` patterns that find the
 * messages they sent (step 1.6b, ADR-0009), each pattern at most once.
 *
 * The two sides of this join never agree on spelling. The contacts provider
 * hands back whatever the user typed when they saved the number -- `+91 98765
 * 00000`, `098765 00000`, `98765-00000` -- and `content://sms.address` holds
 * whatever arrived on the network, which for the same person may be
 * `+919876500000` one week and `09876500000` the next. There is no equality
 * between those strings and no SQLite function to impose one, so
 * `WHERE address IN (...)` on raw numbers finds nothing most of the time.
 *
 * What is stable is the tail. An Indian mobile number is ten digits, and
 * everything in front of them -- `+91`, `0`, `0091`, a space, a dash -- is a way
 * of writing the same subscriber, so a number's **last ten digits** identify it
 * and a trailing `LIKE` pattern matches every spelling of it. That is already
 * this app's rule for the same problem in another place:
 * `SenderParser.phoneSenderKey` keys a user's category override on the last ten
 * digits, so `+919876543210` and `09876543210` are one sender. 1.6b matches it
 * rather than inventing a second answer, and ADR-0009 records what both cost.
 *
 * The digits are taken from the number itself and `NORMALIZED_NUMBER` is never
 * read, although the contacts provider offers it: that column is the E.164 form,
 * it is nullable by documentation ("left null if the provider fails to infer
 * it"), and under a suffix rule it says nothing new -- the last ten digits of
 * `+919876500000` and of `098765 00000` are the same ten digits. A column that
 * can be absent and cannot change the answer is a column not to depend on.
 *
 * De-duplicated **after** reduction rather than before: a contact with
 * `+919876500000` on their mobile and `098765 00000` on a second row is one
 * number written twice, and the whole point of the suffix is that it cannot tell
 * them apart. One pattern instead of two is one comparison fewer against every
 * row of a scan that cannot use an index.
 *
 * A number that cannot supply [SUFFIX_DIGITS] digits is left out, and that is
 * the rule's own boundary rather than a safety reflex. What justifies matching on
 * a suffix is that a fixed-length subscriber number sits at the end of every way
 * of writing it; a short code like `56767` or `121` has no such tail, and `%121`
 * would match every number that happens to end in 121 -- one in a thousand of
 * them. Those senders are not lost to search: step 1.6a already matches
 * `address` against the query directly, so a short code is found by typing it.
 * What is lost is finding one by the *name* it is saved under, which ADR-0009
 * states as the price.
 *
 * Every pattern is a `%` followed by [SUFFIX_DIGITS] characters that have been
 * through `Char::isDigit`, which is why the `LIKE` these go into is the only one
 * in this app with no `ESCAPE` clause after it: there is no `%`, `_` or
 * backslash left in the pattern for `LIKE` to read as a wildcard. Anything built
 * out of what the *user* typed goes through `likeContains` and
 * [LIKE_ESCAPE_CLAUSE] instead, and the difference between the two is exactly
 * who wrote the string.
 */
internal fun addressSuffixPatterns(numbers: List<String>): List<String> =
    numbers
        .map { number -> number.filter(Char::isDigit) }
        .filter { digits -> digits.length >= SUFFIX_DIGITS }
        .map { digits -> "%${digits.takeLast(SUFFIX_DIGITS)}" }
        .distinct()

/**
 * The length of an Indian mobile number, which is what makes the suffix rule
 * true (ADR-0009). The same constant as `SenderParser.SENDER_KEY_PHONE_DIGITS`,
 * in a module that cannot see it: `:core:data` may not depend on
 * `:core:classifier` (docs/03 §1), and moving a classifier internal into
 * `:core:model` to share one integer would be a bigger change to the module
 * graph than the integer is worth. ADR-0009 names the duplication so the next
 * person to touch either finds the other.
 */
internal const val SUFFIX_DIGITS = 10
