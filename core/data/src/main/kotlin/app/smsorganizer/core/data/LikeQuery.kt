package app.smsorganizer.core.data

/**
 * What the user typed, turned into a `LIKE` pattern that means what they typed
 * (step 1.6a, docs/04 §7).
 *
 * `LIKE` reads `%` as "anything" and `_` as "any one character", so a search for
 * `50%` would otherwise match every message containing "50" and a search for
 * `_` would match every message in the provider. Both are characters an Indian
 * inbox is full of: "50% off", "IMPS/P2A_123456".
 *
 * The escape character has to be declared by the statement, which is why every
 * selection that uses this also carries [LIKE_ESCAPE_CLAUSE] -- SQLite has no
 * default one, and `LIKE '\%'` without it looks for a backslash followed by
 * anything.
 */
internal fun likeContains(query: String): String = "%${escapeLike(query)}%"

/**
 * Appended to a `LIKE` in a selection, naming the backslash as the escape.
 *
 * A literal in the selection and not a bound argument: `ESCAPE` is part of the
 * statement's grammar, not a value, so a `?` here is a syntax error rather than
 * a parameter.
 */
internal const val LIKE_ESCAPE_CLAUSE = " ESCAPE '\\'"

private fun escapeLike(query: String): String =
    buildString(query.length) {
        query.forEach { character ->
            if (character in LIKE_WILDCARDS) append(ESCAPE)
            append(character)
        }
    }

/**
 * The backslash itself is in the set: escaping `\` as `\\` is what keeps a
 * query that ends in one from escaping the `%` this function appends, which
 * would turn the pattern into a search for a literal percent sign.
 */
private val LIKE_WILDCARDS = charArrayOf('%', '_', '\\')

private const val ESCAPE = '\\'
