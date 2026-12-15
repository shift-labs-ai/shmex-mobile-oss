package ai.shiftlabs.shmex.service

/** Field ids can repeat (especially in Compose). A new input session invalidates old results. */
internal data class InputTarget(val app: String, val field: Int, val type: Int, val session: Long) {
    fun accepts(current: InputTarget?): Boolean = this == current
}

internal fun allowHint(optedIn: Boolean, privateField: Boolean) = optedIn && !privateField
