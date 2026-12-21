package io.github.jcool_j.pocketil.data

import androidx.activity.ComponentActivity

/** Application updates are managed by F-Droid. Offline map packs use DataManager independently. */
@Suppress("UNUSED_PARAMETER")
internal class DistributionUpdater(activity: ComponentActivity, changed: () -> Unit) {
    val state = AppUpdateState()
    val checkManually: (() -> Unit)? = null
    fun checkSilently(checkNetwork: Boolean = true) = Unit
    fun close() = Unit
}
