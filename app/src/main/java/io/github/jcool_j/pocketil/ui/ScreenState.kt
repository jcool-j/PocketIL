package io.github.jcool_j.pocketil.ui

/** Which screen layer is on top right now. Controllers report enter/exit;
 * MainActivity owns back handling. Stages 3-4 of the report will add
 * RESULTS and PLACE_CARD layers here. */
class ScreenState {
    enum class Layer { MAP, SETTINGS }

    var top: Layer = Layer.MAP
        private set

    fun enter(layer: Layer) {
        top = layer
    }

    fun exit(layer: Layer) {
        if (top == layer) top = Layer.MAP
    }
}
