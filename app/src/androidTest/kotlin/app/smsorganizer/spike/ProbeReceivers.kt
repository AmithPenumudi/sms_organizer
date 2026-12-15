package app.smsorganizer.spike

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/** Logs that it was reached. Not exported: the question is whether `adb shell am broadcast -n` can reach it. */
class ProbeReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        Log.i(SPIKE_TAG, "receiver-reached name=ProbeReceiver exported=false")
    }
}

/** The control: identical, but exported. If this is not reached either, the method cannot deliver and a negative above is void. */
class ControlReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        Log.i(SPIKE_TAG, "receiver-reached name=ControlReceiver exported=true")
    }
}

internal const val SPIKE_TAG = "SPIKE"
