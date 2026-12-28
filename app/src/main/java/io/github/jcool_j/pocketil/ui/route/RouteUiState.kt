package io.github.jcool_j.pocketil.ui.route

/** Display data only. The host keeps routing requests, permissions, and map geometry. */
sealed interface RouteUiState {
    val destination: String

    data class Loading(
        override val destination: String,
        val phase: Phase = Phase.CALCULATING,
    ) : RouteUiState {
        enum class Phase { WAITING_FOR_LOCATION, CALCULATING }
    }

    data class Ready(
        override val destination: String,
        val duration: String,
        val distance: String,
        val steps: List<String>,
        val canNavigate: Boolean = steps.isNotEmpty(),
    ) : RouteUiState

    data class Failure(
        override val destination: String,
        val reason: Reason,
    ) : RouteUiState {
        enum class Reason { LOCATION_UNAVAILABLE, OFFLINE_DATA_MISSING, NO_ROUTE }
    }
}
