package club.touchtech.openmemeband.protocol.keyimport

import club.touchtech.openmemeband.protocol.devices.DeviceRegistry

/**
 * Which of the keys found in Mi Fitness logs belongs to the chosen band. A key is only picked on
 * its own when nothing else in the logs could be that band; otherwise the user chooses.
 */
public object KeyPick {
    /**
     * The one record in [found] for the band at Bluetooth [address] named [name], or null when none
     * or several could be it.
     *
     * A record whose masked MAC is the end of [address] is that band. With none, records with
     * another MAC, or for another known model, are ruled out; the one left counts only if its name
     * or model matches the band's. With no band chosen, a lone record is picked.
     */
    public fun forBand(found: List<FoundKey>, address: String?, name: String?): FoundKey? {
        val mac = address?.trim().orEmpty()
        if (mac.isEmpty()) return found.singleOrNull()
        val byMac = found.filter { record -> record.macTail()?.let { mac.endsWith(it, ignoreCase = true) } == true }
        if (byMac.isNotEmpty()) return byMac.singleOrNull()

        val profile = DeviceRegistry.byName(name)?.id
        val possible = found.filter { it.macTail() == null && (it.profile == null || it.profile?.id == profile) }
        val only = possible.singleOrNull() ?: return null
        val sameName = !name.isNullOrBlank() && only.name.trim().equals(name.trim(), ignoreCase = true)
        val sameModel = profile != null && only.profile?.id == profile
        return only.takeIf { sameName || sameModel }
    }

    /** The readable end of the masked MAC, e.g. `4A:81`; null when it has less than two whole bytes. */
    private fun FoundKey.macTail(): String? = MAC_TAIL.find(maskedMac.trim())?.value

    private val MAC_TAIL = Regex("[0-9A-Fa-f]{2}(?::[0-9A-Fa-f]{2})+$")
}
