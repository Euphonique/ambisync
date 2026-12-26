package app.ambisync.capture

import app.ambisync.adb.AdbSelfException

sealed interface CaptureState {
    data object Idle : CaptureState
    data object Connecting : CaptureState
    data object StartingHelper : CaptureState

    /** [fps] is measured over the last second; 0 means the picture has not changed. */
    data class Running(val width: Int, val height: Int, val fps: Float, val source: String = "") : CaptureState

    data class Error(val reason: Reason, val message: String, val retryInMs: Long) : CaptureState

    enum class Reason { AdbDisabled, AdbUnauthorized, HelperFailed, ConnectionLost, Unknown }

    companion object {
        fun reasonOf(e: Throwable): Reason = when (e) {
            is AdbSelfException -> when (e.reason) {
                AdbSelfException.Reason.Disabled -> Reason.AdbDisabled
                AdbSelfException.Reason.Unauthorized -> Reason.AdbUnauthorized
                AdbSelfException.Reason.Failed -> Reason.ConnectionLost
            }
            is HelperStartException -> Reason.HelperFailed
            is java.io.IOException -> Reason.ConnectionLost
            else -> Reason.Unknown
        }
    }
}

class HelperStartException(message: String) : Exception(message)
