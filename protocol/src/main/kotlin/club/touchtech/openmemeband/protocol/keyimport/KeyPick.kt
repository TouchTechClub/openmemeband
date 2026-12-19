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
     * A record whose masked MAC is the end of [address] is that band. A record without a MAC could
     * be any unit of its model, so it counts only when it is the only record in the logs, its name
     * is the band's, and its Mi Fitness model id belongs to the band's model (a blank or unknown id
     * is no evidence); anything else goes to the user. A record whose fields
     * couldn't be tied to its key ([FoundKey.certain]) also sends every key to the user. With no
     * band chosen, a lone record is picked.
     */
    public fun forBand(found: List<FoundKey>, address: String?, name: String?): FoundKey? {
        val mac = address?.trim().orEmpty()
        if (mac.isEmpty()) return found.singleOrNull()
        if (found.any { !it.certain }) return null
        val byMac = found.filter { record -> record.macTail()?.let { mac.endsWith(it, ignoreCase = true) } == true }
        if (byMac.isNotEmpty()) return byMac.singleOrNull()

        val only = found.singleOrNull()?.takeIf { it.macTail() == null } ?: return null
        val bandModel = DeviceRegistry.byName(name) ?: return null
        // The record's name already had its say: its model id has to vouch for the model on its own.
        val recordModel = DeviceRegistry.byMiFitnessModel(only.model) ?: return null
        val sameName = only.name.trim().equals(name?.trim(), ignoreCase = true)
        return only.takeIf { sameName && recordModel.id == bandModel.id }
    }

    /** The readable end of the masked MAC, e.g. `4A:81`; null when it has less than two whole bytes. */
    private fun FoundKey.macTail(): String? = MAC_TAIL.find(maskedMac.trim())?.value

    private val MAC_TAIL = Regex("[0-9A-Fa-f]{2}(?::[0-9A-Fa-f]{2})+$")
}
