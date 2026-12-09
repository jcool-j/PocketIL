package io.github.jcool_j.pocketil.ui

/** Which screen layer is on top right now. Controllers report enter/exit;
 * MainActivity owns back handling (stage 3: settings first, then the place
 * sheet, then search results). */
class ScreenState {
    enum class Layer { MAP, SETTINGS, SAVED, RESULTS, PLACE }

    var top: Layer = Layer.MAP
        private set

    fun enter(layer: Layer) {
        top = layer
    }

    fun exit(layer: Layer) {
        if (top == layer) top = Layer.MAP
    }
}
