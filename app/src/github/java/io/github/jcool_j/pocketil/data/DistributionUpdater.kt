package io.github.jcool_j.pocketil.data

import android.content.Intent
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

internal class DistributionUpdater(activity: ComponentActivity, changed: () -> Unit) {
    private val permission: ActivityResultLauncher<Intent> = activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        onPermissionResult()
    }
    private val updater: AppUpdater = AppUpdater(activity, permission::launch, changed)

    val state get() = updater.state
    val checkManually: (() -> Unit) = { updater.check(silent = false) }
    fun checkSilently(checkNetwork: Boolean = true) = updater.check(silent = true, checkNetwork = checkNetwork)
    fun close() = updater.close()
    private fun onPermissionResult() { updater.onPermissionResult() }
}
