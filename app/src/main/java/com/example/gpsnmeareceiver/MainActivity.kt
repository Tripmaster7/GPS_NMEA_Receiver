package com.example.gpsnmeareceiver

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.view.Gravity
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
    private val nmeaBuffer = StringBuilder()
    private val maxNmeaLines = 100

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
            unbindService(connection)
            bound = false
        }
    }

    private fun setupServiceCallbacks() {
        service?.onStatusChanged = { status ->
            runOnUiThread { binding.tvStatus.text = "Status: $status" }
        }
        service?.onNmeaReceived = { nmea ->
            runOnUiThread { appendNmea(nmea) }
        }
        service?.onLocationUpdated = { lat, lon, alt ->
            runOnUiThread {
                binding.tvLocation.text = "Location: %.6f, %.6f  Alt: %.1f m".format(lat, lon, alt)
            }
        }
        service?.onClientListChanged = { clients ->
            runOnUiThread { updateClientList(clients) }
        }
    }

    private fun updateClientList(clients: List<ConnectedClient>) {
        binding.clientsContainer.removeAllViews()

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

            val label = TextView(this).apply {
                text = client.address
                textSize = 13f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val toggle = Switch(this).apply {
                isChecked = client.enabled
                setOnCheckedChangeListener { _, isChecked ->
                    service?.setClientEnabled(client.address, isChecked)
                }
            }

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
        } else {
            val intent = Intent(this, NmeaForwardingService::class.java)
            ContextCompat.startForegroundService(this, intent)

            service?.startServer()
            serverRunning = true
            binding.btnStartStop.text = getString(R.string.btn_stop)
            val ip = service?.getLocalIpAddress() ?: "unknown"
            val port = service?.getPort() ?: NmeaForwardingService.DEFAULT_PORT
            binding.tvServerInfo.text = "Server: $ip:$port"
        }
    }

    private fun appendNmea(line: String) {
        nmeaBuffer.appendLine(line)
        val lines = nmeaBuffer.lines()
        if (lines.size > maxNmeaLines) {
            nmeaBuffer.clear()
            nmeaBuffer.append(lines.takeLast(maxNmeaLines).joinToString("\n"))
        }
        binding.tvNmeaOutput.text = nmeaBuffer.toString()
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
