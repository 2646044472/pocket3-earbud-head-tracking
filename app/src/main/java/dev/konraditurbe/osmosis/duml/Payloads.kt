package dev.konraditurbe.osmosis.duml

// Vendored/adapted from https://github.com/dimadesu/dji-remote (com.dimadesu.djiremote.dji.DjiPayloads).
// MIT License.

/** DJI string field: [len:u8][utf8 bytes]. */
fun djiPackString(value: String): ByteArray {
    val data = value.toByteArray(Charsets.UTF_8)
    val writer = ByteWriter()
    writer.writeUInt8(data.size)
    writer.writeBytes(data)
    return writer.data
}

/** Camera pairing. The operator is asked to approve this app installation on the camera. */
class DjiPairMessagePayload(
    private val pairPinCode: String,
    private val identifier: String,
) {
    companion object {
        fun newInstallIdentity() = java.util.UUID.randomUUID().toString().replace("-","")
        fun valid(value:String) = value.matches(Regex("[0-9a-f]{32}"))
    }

    fun encode(): ByteArray {
        require(valid(identifier))
        return djiPackString(identifier)+djiPackString(pairPinCode)
    }
}
