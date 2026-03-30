package com.example.gpsnmeareceiver

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.example.gpsnmeareceiver.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var service: NmeaForwardingService? = null
    private var bound = false
    private var serverRunning = false
    private val positionLog = StringBuilder()
    private val maxLogLines = 50
    private var lastLat: Double? = null
    private var lastLon: Double? = null
    private var lastAlt: Double? = null
    private var positionCount = 0

    // Map of client address -> dot view and last activity timestamp
    private val activityDots = mutableMapOf<String, View>()
    private val lastActivityTime = mutableMapOf<String, Long>()
    private val handler = Handler(Looper.getMainLooper())
    private var statusUpdateRunnable: Runnable? = null

    private companion object {
        const val GREEN_THRESHOLD_MS = 10_000L
        const val YELLOW_THRESHOLD_MS = 30_000L
        const val STATUS_UPDATE_INTERVAL_MS = 2_000L
        const val COLOR_GREEN = 0xFF4CAF50.toInt()
        const val COLOR_YELLOW = 0xFFFFC107.toInt()
        const val COLOR_RED = 0xFFF44336.toInt()
        const val COLOR_GREY = 0xFF9E9E9E.toInt()
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val localBinder = binder as NmeaForwardingService.LocalBinder
            service = localBinder.getService()
            bound = true
            setupServiceCallbacks()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            bound = false
        }
    }

    private val permissionRequest = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        if (perms.values.all { it }) {
            toggleServer()
        } else {
            binding.tvStatus.text = "Permissions denied"
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnStartStop.setOnClickListener {
            if (checkPermissions()) {
                toggleServer()
            } else {
                requestPermissions()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val intent = Intent(this, NmeaForwardingService::class.java)
        bindService(intent, connection, BIND_AUTO_CREATE)
    }

    override fun onStop() {
        super.onStop()
        if (bound) {
            service?.onStatusChanged = null
            service?.onNmeaReceived = null
            service?.onLocationUpdated = null
            service?.onClientListChanged = null
            service?.onClientActivity = null
            unbindService(connection)
            bound = false
        }
    }

    private fun setupServiceCallbacks() {
        service?.onStatusChanged = { status ->
            runOnUiThread { binding.tvStatus.text = "Status: $status" }
        }
        service?.onNmeaReceived = { _ ->
            // NMEA raw display removed; positions shown in log
        }
        service?.onLocationUpdated = { lat, lon, alt ->
            runOnUiThread {
                binding.tvLocation.text = "Location: %.6f, %.6f  Alt: %.1f m".format(lat, lon, alt)
                logPositionChange(lat, lon, alt)
            }
        }
        service?.onClientListChanged = { clients ->
            runOnUiThread { updateClientList(clients) }
        }
        service?.onClientActivity = { address ->
            runOnUiThread { onClientActivity(address) }
        }
    }

    private fun logPositionChange(lat: Double, lon: Double, alt: Double) {
        val changed = lastLat == null
                || Math.abs(lat - (lastLat ?: 0.0)) > 0.000001
                || Math.abs(lon - (lastLon ?: 0.0)) > 0.000001
                || Math.abs(alt - (lastAlt ?: 0.0)) > 0.1

        if (!changed) return

        lastLat = lat
        lastLon = lon
        lastAlt = alt
        positionCount++

        val entry = "#$positionCount  %.6f, %.6f  Alt: %.1f m".format(lat, lon, alt)
        positionLog.appendLine(entry)

        val lines = positionLog.lines()
        if (lines.size > maxLogLines) {
            positionLog.clear()
            positionLog.append(lines.takeLast(maxLogLines).joinToString("\n"))
        }
        binding.tvNmeaOutput.text = positionLog.toString()
    }

    private fun onClientActivity(address: String) {
        lastActivityTime[address] = System.currentTimeMillis()
        updateDotColor(address)
    }

    private fun updateDotColor(address: String) {
        val dot = activityDots[address] ?: return
        val lastTime = lastActivityTime[address] ?: return
        val elapsed = System.currentTimeMillis() - lastTime
        val color = when {
            elapsed < GREEN_THRESHOLD_MS -> COLOR_GREEN
            elapsed < YELLOW_THRESHOLD_MS -> COLOR_YELLOW
            else -> COLOR_RED
        }
        val drawable = dot.background as? GradientDrawable ?: return
        drawable.setColor(color)
        dot.alpha = 1.0f
    }

    private fun startStatusUpdates() {
        statusUpdateRunnable = object : Runnable {
            override fun run() {
                for (address in activityDots.keys) {
                    updateDotColor(address)
                }
                handler.postDelayed(this, STATUS_UPDATE_INTERVAL_MS)
            }
        }
        handler.postDelayed(statusUpdateRunnable!!, STATUS_UPDATE_INTERVAL_MS)
    }

    private fun stopStatusUpdates() {
        statusUpdateRunnable?.let { handler.removeCallbacks(it) }
        statusUpdateRunnable = null
    }

    private fun createActivityDot(): View {
        val size = (14 * resources.displayMetrics.density).toInt()
        val dot = View(this).apply {
            val drawable = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(COLOR_GREY)
            }
            background = drawable
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                marginStart = (4 * resources.displayMetrics.density).toInt()
                marginEnd = (8 * resources.displayMetrics.density).toInt()
            }
            alpha = 1.0f
        }
        return dot
    }

    private fun updateClientList(clients: List<ConnectedClient>) {
        binding.clientsContainer.removeAllViews()
        activityDots.clear()

        if (clients.isEmpty()) {
            val noClients = TextView(this).apply {
                text = getString(R.string.no_clients)
                textSize = 12f
                setTextColor(0xFF888888.toInt())
            }
            binding.clientsContainer.addView(noClients)
            return
        }

        for (client in clients) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                val params = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                params.bottomMargin = 4
                layoutParams = params
            }

            val dot = createActivityDot()
            if (client.connected) {
                activityDots[client.address] = dot
                // Apply current color if we have activity data
                if (lastActivityTime.containsKey(client.address)) {
                    updateDotColor(client.address)
                }
            }

            val statusText = if (client.connected) " (connected)" else " (blocked)"
            val label = TextView(this).apply {
                text = "${client.address}$statusText"
                textSize = 13f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                if (!client.connected) setTextColor(0xFFCC0000.toInt())
            }

            val toggle = Switch(this).apply {
                isChecked = client.enabled && client.connected
                setOnCheckedChangeListener { _, isChecked ->
                    service?.setClientEnabled(client.address, isChecked)
                }
            }

            row.addView(dot)
            row.addView(label)
            row.addView(toggle)
            binding.clientsContainer.addView(row)
        }
    }

    private fun toggleServer() {
        if (!bound) return
        if (serverRunning) {
            service?.stopServer()
            serverRunning = false
            binding.btnStartStop.text = getString(R.string.btn_start)
            binding.tvServerInfo.text = "Server stopped"
            binding.tvStatus.text = getString(R.string.status_stopped)
            updateClientList(emptyList())
            stopStatusUpdates()
            lastActivityTime.clear()
            positionLog.clear()
            lastLat = null
            lastLon = null
            lastAlt = null
            positionCount = 0
            binding.tvNmeaOutput.text = ""
        } else {
            val intent = Intent(this, NmeaForwardingService::class.java)
            ContextCompat.startForegroundService(this, intent)

            service?.startServer()
            serverRunning = true
            binding.btnStartStop.text = getString(R.string.btn_stop)
            val ip = service?.getLocalIpAddress() ?: "unknown"
            val port = service?.getPort() ?: NmeaForwardingService.DEFAULT_PORT
            binding.tvServerInfo.text = "Server: $ip:$port"
            startStatusUpdates()
        }
    }

    private fun checkPermissions(): Boolean {
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION)
        val notif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
        } else PackageManager.PERMISSION_GRANTED
        return fine == PackageManager.PERMISSION_GRANTED
                && coarse == PackageManager.PERMISSION_GRANTED
                && notif == PackageManager.PERMISSION_GRANTED
    }

    private fun requestPermissions() {
        val perms = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        permissionRequest.launch(perms.toTypedArray())
    }
}
