package com.example.gpsnmeareceiver

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

data class ConnectedClient(
    val address: String,
    val socket: Socket?,
    var enabled: Boolean = true,
    var connected: Boolean = true
)

class NmeaForwardingService : Service() {

    companion object {
        const val CHANNEL_ID = "nmea_forwarding_channel"
        const val NOTIFICATION_ID = 1
        const val DEFAULT_PORT = 10110
        private const val MAX_NMEA_LINE_LENGTH = 82 // NMEA standard max
        private const val MAX_CLIENTS = 5
        private const val SOCKET_TIMEOUT_MS = 60_000
    }

    inner class LocalBinder : Binder() {
        fun getService(): NmeaForwardingService = this@NmeaForwardingService
    }

    private val binder = LocalBinder()
    private var serverSocket: ServerSocket? = null
    private var serverThread: Thread? = null
    @Volatile
    private var isRunning = false
    private var mockProvider: MockLocationProvider? = null
    private val nmeaParser = NmeaParser()
    private var port = DEFAULT_PORT

    private val connectedClients = CopyOnWriteArrayList<ConnectedClient>()
    private val blockedAddresses = ConcurrentHashMap<String, Boolean>()

    var onStatusChanged: ((String) -> Unit)? = null
    var onNmeaReceived: ((String) -> Unit)? = null
    var onLocationUpdated: ((Double, Double, Double) -> Unit)? = null
    var onClientListChanged: ((List<ConnectedClient>) -> Unit)? = null
    var onClientActivity: ((String) -> Unit)? = null

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    fun getClients(): List<ConnectedClient> = connectedClients.toList()

    fun setClientEnabled(address: String, enabled: Boolean) {
        if (enabled) {
            // Re-enable: remove from blocked list, remove stale entry so client can reconnect
            blockedAddresses.remove(address)
            connectedClients.removeAll { it.address == address && !it.connected }
            onClientListChanged?.invoke(connectedClients.toList())
            onStatusChanged?.invoke("Unblocked $address — client may reconnect")
        } else {
            // Disable: block and disconnect
            blockedAddresses[address] = true
            connectedClients.find { it.address == address && it.connected }?.let { client ->
                client.enabled = false
                try { client.socket?.close() } catch (_: Exception) {}
            }
            onClientListChanged?.invoke(connectedClients.toList())
        }
    }

    fun getBlockedAddresses(): Set<String> = blockedAddresses.keys.toSet()

    fun startServer(port: Int = DEFAULT_PORT) {
        if (isRunning) return
        this.port = port

        try {
            mockProvider = MockLocationProvider(this)
            mockProvider?.start()
        } catch (e: Exception) {
            onStatusChanged?.invoke("Error: ${e.message}")
            return
        }

        isRunning = true
        startForeground(NOTIFICATION_ID, buildNotification())

        serverThread = Thread {
            try {
                val socket = ServerSocket()
                socket.reuseAddress = true
                socket.bind(InetSocketAddress(port))
                serverSocket = socket
                onStatusChanged?.invoke("Listening on port $port")

                while (isRunning) {
                    try {
                        val client = serverSocket?.accept() ?: break
                        handleIncomingConnection(client)
                    } catch (_: Exception) {
                        if (!isRunning) break
                    }
                }
            } catch (e: Exception) {
                onStatusChanged?.invoke("Server error: ${e.message}")
            }
        }.also { it.isDaemon = true; it.start() }
    }

    private fun handleIncomingConnection(socket: Socket) {
        val clientIp = (socket.inetAddress as? Inet4Address)?.hostAddress
            ?: socket.inetAddress.hostAddress ?: "unknown"

        // Reject if not on same local network
        if (!isOnLocalNetwork(socket.inetAddress)) {
            onStatusChanged?.invoke("Rejected non-local connection: $clientIp")
            try { socket.close() } catch (_: Exception) {}
            return
        }

        // Reject if blocked
        if (blockedAddresses.containsKey(clientIp)) {
            onStatusChanged?.invoke("Rejected blocked client: $clientIp")
            try { socket.close() } catch (_: Exception) {}
            return
        }

        // Reject if too many clients
        if (connectedClients.size >= MAX_CLIENTS) {
            onStatusChanged?.invoke("Rejected: max clients reached ($MAX_CLIENTS)")
            try { socket.close() } catch (_: Exception) {}
            return
        }

        socket.soTimeout = SOCKET_TIMEOUT_MS

        val client = ConnectedClient(address = clientIp, socket = socket, enabled = true)
        connectedClients.add(client)
        onClientListChanged?.invoke(connectedClients.toList())
        onStatusChanged?.invoke("Client connected: $clientIp")

        Thread {
            try {
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.US_ASCII))
                while (isRunning && !socket.isClosed) {
                    val line = reader.readLine() ?: break

                    // Signal activity on any received data
                    onClientActivity?.invoke(clientIp)

                    // Ignore oversized lines
                    if (line.length > MAX_NMEA_LINE_LENGTH) continue

                    // Only process if client is still enabled
                    if (!client.enabled) continue

                    // Basic NMEA format validation
                    if (!line.startsWith("$") && !line.startsWith("!")) continue

                    onNmeaReceived?.invoke(line)

                    val location = nmeaParser.parse(line)
                    if (location != null) {
                        mockProvider?.pushLocation(location)
                        onLocationUpdated?.invoke(
                            location.latitude, location.longitude, location.altitude
                        )
                    }
                }
            } catch (_: Exception) {
                // Client disconnected or read error
            } finally {
                client.connected = false
                try { socket.close() } catch (_: Exception) {}
                if (!blockedAddresses.containsKey(client.address)) {
                    // Normal disconnect: remove from list
                    connectedClients.remove(client)
                }
                onClientListChanged?.invoke(connectedClients.toList())
                onStatusChanged?.invoke("Client disconnected: ${client.address}")
            }
        }.also { it.isDaemon = true; it.start() }
    }

    private fun isOnLocalNetwork(remoteAddress: InetAddress): Boolean {
        // Always allow loopback
        if (remoteAddress.isLoopbackAddress) return true

        // Check against all local network interfaces (not just active network)
        // This handles WiFi, ethernet, USB tethering, etc.
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue

                for (ifAddr in iface.interfaceAddresses) {
                    val localAddr = ifAddr.address
                    if (localAddr !is Inet4Address) continue

                    val prefixLength = ifAddr.networkPrefixLength.toInt()
                    if (isSameSubnet(localAddr, remoteAddress, prefixLength)) {
                        return true
                    }
                }
            }
        } catch (_: Exception) {}

        return false
    }

    private fun isSameSubnet(local: InetAddress, remote: InetAddress, prefixLength: Int): Boolean {
        val localBytes = local.address
        val remoteBytes = remote.address
        if (localBytes.size != remoteBytes.size) return false

        val fullBytes = prefixLength / 8
        val remainingBits = prefixLength % 8

        for (i in 0 until fullBytes) {
            if (localBytes[i] != remoteBytes[i]) return false
        }

        if (remainingBits > 0 && fullBytes < localBytes.size) {
            val mask = (0xFF shl (8 - remainingBits)) and 0xFF
            if ((localBytes[fullBytes].toInt() and mask) != (remoteBytes[fullBytes].toInt() and mask)) {
                return false
            }
        }

        return true
    }

    fun stopServer() {
        isRunning = false
        // Close all client sockets
        for (client in connectedClients) {
            try { client.socket?.close() } catch (_: Exception) {}
        }
        connectedClients.clear()
        try { serverSocket?.close() } catch (_: Exception) {}
        serverSocket = null
        serverThread = null
        mockProvider?.stop()
        mockProvider = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        onStatusChanged?.invoke("Server stopped")
        onClientListChanged?.invoke(emptyList())
    }

    fun getLocalIpAddress(): String {
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val networkInterface = interfaces.nextElement()
                if (!networkInterface.isUp || networkInterface.isLoopback) continue
                val addresses = networkInterface.inetAddresses
                while (addresses.hasMoreElements()) {
                    val address = addresses.nextElement()
                    if (!address.isLoopbackAddress && address is Inet4Address) {
                        return address.hostAddress ?: "unknown"
                    }
                }
            }
        } catch (_: Exception) {}
        return "unknown"
    }

    fun getPort(): Int = port

    override fun onDestroy() {
        stopServer()
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "NMEA Forwarding",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "NMEA location forwarding service"
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val intent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this, 0, intent, PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("NMEA Forwarding Active")
            .setContentText("Receiving NMEA data on port $port")
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()
    }
}
