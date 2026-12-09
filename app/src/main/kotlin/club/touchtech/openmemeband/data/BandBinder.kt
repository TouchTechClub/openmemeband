package club.touchtech.openmemeband.data

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import androidx.annotation.RequiresPermission
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.auth.AuthKey
import club.touchtech.openmemeband.protocol.messages.PhoneInfo
import club.touchtech.openmemeband.protocol.session.BindEvent
import club.touchtech.openmemeband.protocol.session.BindFailure
import club.touchtech.openmemeband.protocol.session.BindInfo
import club.touchtech.openmemeband.protocol.session.BindSession
import club.touchtech.openmemeband.protocol.session.BindStage
import java.io.IOException
import java.security.SecureRandom
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A band seen while searching. [bonded]: the phone already has a Bluetooth pairing for it. */
data class FoundBand(val address: String, val name: String?, val rssi: Int?, val bonded: Boolean, val viaClassic: Boolean)

/** Where a pairing attempt is. */
sealed interface PairState {
    data object Idle : PairState

    /** Waiting for Android's own Bluetooth pairing (the system may show a dialog). */
    data object Bonding : PairState
    data object Connecting : PairState
    data class Working(val stage: BindStage) : PairState

    /** The band should be asking for a tap to confirm. */
    data object ConfirmOnBand : PairState

    /** The band uses a code: type the one it shows. [wrong]: the last one didn't match. */
    data class NeedCode(val wrong: Boolean) : PairState

    data class Done(val info: BindInfo) : PairState
    data class Failed(val error: PairError, val detail: String) : PairState
}

enum class PairError { CANT_REACH, BOND_FAILED, TIMEOUT, ALREADY_BOUND, UNSUPPORTED_MODE, BAD_SIGNATURE, CANCELLED_ON_BAND, BAND_ERROR, PROTOCOL, DISCONNECTED }

/**
 * Pairs a new or factory-reset band with no Mi Fitness and no account: finds it, makes the
 * Android Bluetooth pairing, then runs the band's local bind ([BindSession]) over the serial link.
 * The bind yields the auth key, which is saved like an imported one.
 */
class BandBinder(private val context: Context, private val manager: BandManager) {
    private val adapter: BluetoothAdapter? get() = context.getSystemService(BluetoothManager::class.java)?.adapter

    private val _state = MutableStateFlow<PairState>(PairState.Idle)
    val state: StateFlow<PairState> = _state.asStateFlow()

    @Volatile
    private var session: BindSession? = null

    fun hasScanPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED

    /**
     * Bands nearby (Bluetooth LE adverts and classic discovery) plus bands the phone already has a
     * pairing for. Emits each device again when its details improve. Stops when collection stops.
     */
    @RequiresPermission(allOf = [Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT])
    fun scan(): Flow<FoundBand> = callbackFlow {
        val bt = adapter ?: run {
            close()
            return@callbackFlow
        }
        val bonded = bt.bondedDevices.orEmpty().map { it.address }.toSet()
        bt.bondedDevices.orEmpty().filter { looksLikeBand(it.name) }.forEach {
            trySend(FoundBand(it.address, it.name, null, bonded = true, viaClassic = true))
        }
        val logged = mutableSetOf<String>()

        val le = object : ScanCallback() {
            @Suppress("MissingPermission")
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val name = result.scanRecord?.deviceName ?: runCatching { result.device.name }.getOrNull()
                if (!looksLikeBand(name)) return
                val address = result.device.address
                if (logged.add("le:$address")) {
                    // The advert's bytes help work out how a reset band announces itself; nothing secret in them.
                    note("Found $name over LE at $address, rssi ${result.rssi}, advert ${result.scanRecord?.bytes?.toHexTrimmed()}")
                }
                trySend(FoundBand(address, name, result.rssi, bonded = address in bonded, viaClassic = false))
            }

            override fun onScanFailed(errorCode: Int) = note("LE scan failed: $errorCode")
        }
        val classic = object : BroadcastReceiver() {
            @Suppress("MissingPermission", "DEPRECATION")
            override fun onReceive(c: Context, intent: Intent) {
                when (intent.action) {
                    BluetoothDevice.ACTION_FOUND -> {
                        val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE) ?: return
                        val name = intent.getStringExtra(BluetoothDevice.EXTRA_NAME) ?: runCatching { device.name }.getOrNull()
                        if (!looksLikeBand(name)) return
                        val rssi = intent.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE).toInt().takeIf { it != Short.MIN_VALUE.toInt() }
                        if (logged.add("bt:${device.address}")) note("Found $name over classic Bluetooth at ${device.address}, type ${device.type}")
                        trySend(FoundBand(device.address, name, rssi, bonded = device.address in bonded, viaClassic = true))
                    }
                    BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> runCatching { bt.startDiscovery() } // keep looking while the screen is open
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(classic, filter, Context.RECEIVER_EXPORTED)
        } else {
            context.registerReceiver(classic, filter)
        }
        note("Searching for bands")
        runCatching { bt.bluetoothLeScanner?.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), le) }
            .onFailure { note("LE scan didn't start: ${it.message}") }
        runCatching { bt.startDiscovery() }.onFailure { note("Discovery didn't start: ${it.message}") }

        awaitClose {
            runCatching { bt.bluetoothLeScanner?.stopScan(le) }
            runCatching { bt.cancelDiscovery() }
            runCatching { context.unregisterReceiver(classic) }
        }
    }

    fun submitCode(code: String) {
        session?.submitCode(code)
    }

    /** Back to idle; call after cancelling a [pair] call or to start over. */
    fun reset() {
        _state.value = PairState.Idle
    }

    /**
     * Pairs with the band at [address]: Android pairing if needed, then the local bind. On success
     * saves the band and its key and turns the background connection on. Cancel the caller to stop.
     */
    @RequiresPermission(allOf = [Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT])
    suspend fun pair(address: String, name: String?) = withContext(Dispatchers.IO) {
        val bt = adapter ?: return@withContext fail(PairError.CANT_REACH, "No Bluetooth adapter")
        runCatching { bt.cancelDiscovery() } // discovery slows connections down a lot
        note("Pairing ${name ?: "band"} at $address without Mi Fitness")

        // The background connection would fight us for the band's serial link.
        manager.setKeepConnected(false)
        delay(1_000)

        val device = bt.getRemoteDevice(address)
        if (device.bondState != BluetoothDevice.BOND_BONDED) {
            _state.value = PairState.Bonding
            note("Starting Bluetooth pairing (bond state ${device.bondState})")
            val started = runCatching { device.createBond() }.getOrDefault(false)
            if (!started) note("createBond didn't start; trying the serial link anyway")
            var waited = 0L
            while (device.bondState == BluetoothDevice.BOND_BONDING || (started && device.bondState == BluetoothDevice.BOND_NONE && waited < 3_000)) {
                if (waited > BOND_TIMEOUT_MS) break
                delay(300)
                waited += 300
            }
            note("Bond state now ${device.bondState} after ${waited / 1000} s")
            if (device.bondState != BluetoothDevice.BOND_BONDED) note("Not bonded; the serial link may ask for pairing itself")
        } else {
            note("Already bonded on the phone. If the band was reset and this fails, forget it in Bluetooth settings first.")
        }

        _state.value = PairState.Connecting
        val sock = openSocket(device) ?: return@withContext fail(PairError.CANT_REACH, "Couldn't open the serial link")
        runBind(sock, address, name)
    }

    @Suppress("MissingPermission")
    private fun openSocket(device: BluetoothDevice): BluetoothSocket? {
        for (secure in listOf(true, false)) {
            val sock = runCatching {
                if (secure) device.createRfcommSocketToServiceRecord(SPP_UUID) else device.createInsecureRfcommSocketToServiceRecord(SPP_UUID)
            }.getOrNull() ?: continue
            try {
                note("Opening ${if (secure) "secure" else "insecure"} serial link")
                sock.connect()
                note("Serial link open")
                return sock
            } catch (e: IOException) {
                note("Couldn't open the ${if (secure) "secure" else "insecure"} link: ${e.message}")
                runCatching { sock.close() }
            }
        }
        return null
    }

    private suspend fun runBind(sock: BluetoothSocket, address: String, name: String?) = coroutineScope {
        var result: PairState? = null
        var boundKey: AuthKey? = null
        val output = sock.outputStream
        var lastStageAt = System.currentTimeMillis()
        val bind = BindSession(
            userId = userId(),
            // Test: with the flag off the Band 10 asks for the online bind (verify mode 1). See if it changes its answer.
            checkDynamicCode = true,
            phone = PhoneInfo(
                apiLevel = Build.VERSION.SDK_INT,
                model = Build.MODEL,
                region = Locale.getDefault().language.take(2).uppercase(Locale.ROOT).ifEmpty { "EN" },
            ),
            send = { bytes ->
                synchronized(output) {
                    output.write(bytes)
                    output.flush()
                }
            },
            onEvent = { event ->
                when (event) {
                    is BindEvent.StageChanged -> {
                        lastStageAt = System.currentTimeMillis()
                        note("Bind stage: ${event.stage.name.lowercase()}")
                        when (event.stage) {
                            BindStage.NEED_CODE -> _state.value = PairState.NeedCode(wrong = false)
                            BindStage.FAILED, BindStage.DONE, BindStage.IDLE -> Unit
                            BindStage.VERIFY -> if (_state.value != PairState.ConfirmOnBand) _state.value = PairState.Working(event.stage)
                            else -> _state.value = PairState.Working(event.stage)
                        }
                    }
                    is BindEvent.Info -> note("Band bind info: ${event.info}")
                    BindEvent.ConfirmOnBand -> _state.value = PairState.ConfirmOnBand
                    BindEvent.WrongCode -> _state.value = PairState.NeedCode(wrong = true)
                    is BindEvent.Trace -> note(event.line)
                    is BindEvent.Bound -> {
                        note("Bound: ${event.info}")
                        result = PairState.Done(event.info)
                        boundKey = event.key
                        runCatching { sock.close() }
                    }
                    is BindEvent.Failed -> {
                        note("Bind failed: ${event.failure}")
                        result = event.failure.toState()
                        runCatching { sock.close() }
                    }
                }
            },
        )
        session = bind

        val closer = launch {
            try {
                awaitCancellation()
            } finally {
                runCatching { sock.close() }
            }
        }
        launch {
            // Each step gets a deadline; waiting for a tap or a typed code gets longer.
            while (true) {
                delay(1_000)
                val limit = when (bind.stage) {
                    BindStage.NEED_CODE -> CODE_TIMEOUT_MS
                    BindStage.VERIFY, BindStage.CONFIRM -> CONFIRM_TIMEOUT_MS
                    BindStage.DONE, BindStage.FAILED -> break
                    else -> STEP_TIMEOUT_MS
                }
                if (System.currentTimeMillis() - lastStageAt > limit) {
                    note("No answer during ${bind.stage.name.lowercase()}")
                    result = result ?: PairState.Failed(PairError.TIMEOUT, bind.stage.name.lowercase())
                    runCatching { sock.close() }
                    break
                }
            }
        }
        try {
            bind.start()
            val input = sock.inputStream
            val buffer = ByteArray(4096)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                bind.onBytes(buffer.copyOf(n))
            }
            note("Band closed the link")
        } catch (e: IOException) {
            if (result == null) note("Link lost: ${e.message}")
        } finally {
            session = null
            closer.cancel()
            coroutineContext.cancelChildren()
        }
        boundKey?.let { save(address, name, it) }
        _state.value = result ?: PairState.Failed(PairError.DISCONNECTED, "during ${bind.stage.name.lowercase()}")
    }

    private suspend fun save(address: String, name: String?, key: AuthKey) {
        manager.settings.saveBand(SavedBand(address, name))
        manager.settings.saveAuthKey(key)
        note("Saved the new band and its key")
        manager.setKeepConnected(true)
    }

    /** The owner id the band stores. No server checks it; we keep one per install so re-pairs match. */
    private fun userId(): String {
        val prefs = context.getSharedPreferences("bind", Context.MODE_PRIVATE)
        prefs.getString(K_USER_ID, null)?.let { return it }
        val id = (1_000_000_000L + SecureRandom().nextLong().mod(8_999_999_999L)).toString()
        prefs.edit().putString(K_USER_ID, id).apply()
        return id
    }

    private fun fail(error: PairError, detail: String) {
        note("Pairing failed: $detail")
        _state.value = PairState.Failed(error, detail)
    }

    private fun BindFailure.toState(): PairState.Failed = when (this) {
        BindFailure.AlreadyBound -> PairState.Failed(PairError.ALREADY_BOUND, toString())
        is BindFailure.UnsupportedMode -> PairState.Failed(PairError.UNSUPPORTED_MODE, "verify mode ${info.verifyMode}, oob mode ${info.oobMode}")
        BindFailure.BadSignature -> PairState.Failed(PairError.BAD_SIGNATURE, toString())
        BindFailure.CancelledOnBand -> PairState.Failed(PairError.CANCELLED_ON_BAND, toString())
        is BindFailure.StepError -> PairState.Failed(PairError.BAND_ERROR, "${step.name.lowercase()}: code $code")
        is BindFailure.UnsupportedTransport -> PairState.Failed(PairError.PROTOCOL, "transport version $version")
        is BindFailure.Protocol -> PairState.Failed(PairError.PROTOCOL, message)
    }

    private fun note(line: String) = LogBook.i("Pair: $line")

    private fun ByteArray.toHexTrimmed(): String {
        var end = size
        while (end > 0 && this[end - 1] == 0.toByte()) end--
        return copyOf(end).joinToString("") { "%02x".format(it) }
    }

    companion object {
        private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        private const val K_USER_ID = "user_id"
        private const val BOND_TIMEOUT_MS = 60_000L
        private const val STEP_TIMEOUT_MS = 20_000L
        private const val CONFIRM_TIMEOUT_MS = 90_000L
        private const val CODE_TIMEOUT_MS = 180_000L

        fun looksLikeBand(name: String?): Boolean {
            val n = name?.lowercase(Locale.ROOT) ?: return false
            return "band" in n || "xiaomi" in n
        }
    }
}
