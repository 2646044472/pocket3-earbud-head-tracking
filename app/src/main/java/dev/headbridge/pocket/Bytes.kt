package dev.headbridge.pocket

internal fun Byte.u() = toInt() and 255
internal fun ByteArray.u16(p: Int) = this[p].u() or (this[p + 1].u() shl 8)
