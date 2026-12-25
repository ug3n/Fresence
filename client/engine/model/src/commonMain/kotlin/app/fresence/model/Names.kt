package app.fresence.model

import kotlin.jvm.JvmInline

@JvmInline
value class AccountName(val value: String) {
    fun isBlank(): Boolean = value.isBlank()

    fun isEmpty(): Boolean = value.isEmpty()

    override fun toString(): String = value
}

@JvmInline
value class RoomName(val value: String) {
    fun isBlank(): Boolean = value.isBlank()

    fun isEmpty(): Boolean = value.isEmpty()

    override fun toString(): String = value
}

@JvmInline
value class DeviceName(val value: String) {
    fun isBlank(): Boolean = value.isBlank()

    fun isEmpty(): Boolean = value.isEmpty()

    override fun toString(): String = value
}
