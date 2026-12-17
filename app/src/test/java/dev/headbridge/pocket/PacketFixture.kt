package dev.headbridge.pocket

internal fun bytes(s:String)=s.filterNot{it.isWhitespace()}.chunked(2).map{it.toInt(16).toByte()}.toByteArray()
