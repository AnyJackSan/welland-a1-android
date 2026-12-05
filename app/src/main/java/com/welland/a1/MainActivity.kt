package com.welland.a1

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.ViewModelProvider
import com.welland.a1.data.CsvExport
import com.welland.a1.health.HealthSyncController
import java.time.LocalDate

class MainActivity : ComponentActivity() {
    private lateinit var model: AppViewModel
    private var pendingMeasurementProfileId: String? = null

    private val nearbyPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (hasBluetoothPermissions()) {
            enableBluetoothOrMeasure()
        } else {
            pendingMeasurementProfileId = null
            model.notifyUser(
                "请在系统设置中允许扫描蓝牙秤所需的权限。位置权限请选择「精确」。",
            )
        }
    }
    private val bluetoothEnable = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            beginMeasurement()
        } else {
            pendingMeasurementProfileId = null
            model.notifyUser("蓝牙尚未开启。")
        }
    }
    private val csvDocument = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        model.exportCsv(result.data?.data.takeIf { result.resultCode == Activity.RESULT_OK })
    }
    private val healthPermissions = registerForActivityResult(HealthSyncController.permissionContract()) { granted ->
        if (granted.any { it in HealthSyncController.permissions }) {
            model.setSyncEnabled(true)
        } else {
            model.refreshHealth()
            model.notifyUser("健康同步尚未授权，本机记录可以继续使用。")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        model = ViewModelProvider(this)[AppViewModel::class.java]
        pendingMeasurementProfileId = savedInstanceState?.getString(PENDING_PROFILE)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, 0x66000000),
        )
        setContent {
            WellandApp(
                model = model,
                startMeasurement = ::requestMeasurement,
                openBluetoothPermissions = {
                    openSystemScreen(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
                },
                exportCsv = ::requestCsv,
                authorizeHealth = ::requestHealthPermissions,
                openHealthProvider = { openSystemScreen(model.health.providerIntent()) },
                openHealthSettings = { openSystemScreen(model.health.settingsIntent()) },
            )
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(PENDING_PROFILE, pendingMeasurementProfileId)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        model.setForeground(true)
    }

    override fun onStop() {
        if (!isChangingConfigurations) {
            model.cancelMeasurement()
            model.setForeground(false)
        }
        super.onStop()
    }

    private fun requestMeasurement(profileId: String) {
        if (pendingMeasurementProfileId != null) return
        pendingMeasurementProfileId = profileId
        if (hasBluetoothPermissions()) {
            enableBluetoothOrMeasure()
        } else {
            nearbyPermission.launch(requiredBluetoothPermissions())
        }
    }

    @SuppressLint("MissingPermission")
    private fun enableBluetoothOrMeasure() {
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter
        try {
            if (adapter != null && !adapter.isEnabled) {
                bluetoothEnable.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            } else {
                beginMeasurement()
            }
        } catch (_: SecurityException) {
            pendingMeasurementProfileId = null
            model.notifyUser("蓝牙权限已更改，请重试。")
        } catch (_: ActivityNotFoundException) {
            pendingMeasurementProfileId = null
            model.notifyUser("请在系统设置中开启蓝牙。")
        }
    }

    private fun beginMeasurement() {
        val profileId = pendingMeasurementProfileId ?: return
        pendingMeasurementProfileId = null
        model.startMeasurement(profileId)
    }

    private fun hasBluetoothPermissions(): Boolean =
        requiredBluetoothPermissions().all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    private fun requiredBluetoothPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.ACCESS_FINE_LOCATION,
            )
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

    private fun requestCsv() {
        if (!model.prepareCsv()) return
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(CsvExport.MIME_TYPE)
            .putExtra(Intent.EXTRA_LOCAL_ONLY, true)
            .putExtra(Intent.EXTRA_TITLE, "体脂记录-${LocalDate.now()}.csv")
        try {
            csvDocument.launch(intent)
        } catch (_: ActivityNotFoundException) {
            model.exportCsv(null)
            model.notifyUser("手机没有可用的文件选择器。")
        }
    }

    private fun requestHealthPermissions() {
        try {
            healthPermissions.launch(HealthSyncController.permissions)
        } catch (_: ActivityNotFoundException) {
            model.notifyUser("设备上的 Health Connect 暂时无法授权。")
        } catch (_: SecurityException) {
            model.notifyUser("设备上的 Health Connect 暂时无法授权。")
        }
    }

    private fun openSystemScreen(intent: Intent) {
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            model.notifyUser("手机没有对应的系统设置页面。")
        } catch (_: SecurityException) {
            model.notifyUser("无法打开对应的系统设置。")
        }
    }

    private companion object {
        const val PENDING_PROFILE = "pending_measurement_profile"
    }
}
