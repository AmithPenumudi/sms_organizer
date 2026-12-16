package app.smsorganizer.core.testing

import app.smsorganizer.core.domain.LabelRebuild

/** [LabelRebuild] that records what it was asked, and can be made to fail as a transaction that rolled back does. */
class FakeLabelRebuild : LabelRebuild {
    /** The classifier version of every rebuild asked for, in order. */
    val calls = mutableListOf<Int>()

    var failure: Throwable? = null

    override suspend fun discardLabelsAndRestartScan(classifierVersion: Int) {
        failure?.let { throw it }
        calls += classifierVersion
    }
}
