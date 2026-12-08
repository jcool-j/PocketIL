package io.github.jcool_j.pocketil.places

import android.content.Context
import io.github.jcool_j.pocketil.ui.Fonts

/**
 * Compatibility shim for the pre-stage-4 name. The bottom place card is now
 * the draggable three-state [PlaceBottomSheet] (report stage 4); this subclass
 * keeps the old constructor and API so the current MainActivity wiring keeps
 * compiling unchanged. New code should use [PlaceBottomSheet] directly; this
 * shim can be deleted once MainActivity is updated (owned by another branch).
 */
@Deprecated(
    message = "Replaced by PlaceBottomSheet (stage 4 bottom sheet).",
    replaceWith = ReplaceWith("PlaceBottomSheet(context, fonts)"),
)
class PlaceCardController(
    context: Context,
    fonts: Fonts,
) : PlaceBottomSheet(context, fonts)
