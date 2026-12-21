package io.github.jcool_j.pocketil.data

/** Status for the app update row, independent of the offline-data transfer. */
data class AppUpdateState(
    val title: String = "עדכון אפליקציה",
    val message: String? = null,
    val busy: Boolean = false,
    val progress: Int? = null,
    val waiting: Boolean = false,
    val error: Boolean = false,
)
