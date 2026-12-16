package com.copydeep.deepkey.ime

import android.graphics.Rect
import android.inputmethodservice.InputMethodService
import android.view.inputmethod.EditorInfo
import com.copydeep.deepkey.ime.prediction.SuggestionEligibility
import com.copydeep.deepkey.keyboard.KeyboardView
import com.copydeep.deepkey.keyboard.clipboard.ClipboardCapsuleView

/**
 * Owns clipboard-capsule visibility arbitration, toast-vs-capsule mutual
 * exclusion, layout synchronization, and IME touchable-region / content-top
 * insets computation for [DeepKeyService].
 */
internal class CapsuleInsetsCoordinator(
    private val isDestroyed: () -> Boolean,
    private val isKeyboardShown: () -> Boolean,
    private val isCapsuleSettingEnabled: () -> Boolean,
    private val editorInfoProvider: () -> EditorInfo?,
    private val pendingCapsuleText: () -> String?,
    private val consumePendingCapsule: () -> Unit,
) {

    private var imeContainer: ImeContainerLayout? = null
    private var capsuleView: ClipboardCapsuleView? = null
    private val insetsLocation = IntArray(2)
    private val capsuleRect = Rect()

    fun attachViews(container: ImeContainerLayout, capsule: ClipboardCapsuleView) {
        imeContainer = container
        capsuleView = capsule
    }

    fun requestRelayoutIfIdle() {
        val container = imeContainer ?: return
        if (!container.isInLayout) {
            container.requestLayout()
        }
    }

    fun isCapsuleAllowedForEditor(): Boolean =
        isCapsuleAllowed(isCapsuleSettingEnabled(), editorInfoProvider()?.inputType)

    fun onNewClip(text: String, view: KeyboardView?) {
        val capsule = capsuleView ?: return
        if (view == null || isDestroyed() || !isKeyboardShown() ||
            !isCapsuleAllowedForEditor() || view.isFullPageActive
        ) {
            return
        }
        view.dismissToast()
        capsule.show(text, view.metrics, view.theme, animate = true)
    }

    fun syncVisibility(view: KeyboardView?, animate: Boolean) {
        val capsule = capsuleView ?: return
        if (view == null) return
        val pending = if (isKeyboardShown() && isCapsuleAllowedForEditor() && !view.isFullPageActive) {
            pendingCapsuleText()
        } else {
            null
        }
        if (pending != null) {
            capsule.show(pending, view.metrics, view.theme, animate = animate)
        } else {
            capsule.hide(animate = false)
        }
    }

    fun onBeforeShowToast(isFullPageActive: Boolean) {
        if (!isFullPageActive) {
            consumePendingCapsule()
        }
        hide()
    }

    fun onSettingChanged(enabled: Boolean) {
        if (!enabled) hide()
    }

    fun hide() {
        capsuleView?.hide(animate = false)
    }

    fun updateLayout(view: KeyboardView) {
        val capsule = capsuleView ?: return
        capsule.updateLayout(
            metrics = view.metrics,
            theme = view.theme,
            headerHeightPx = imeContainer?.headerHeightPx ?: 0,
        )
    }

    fun computeInsets(outInsets: InputMethodService.Insets, view: KeyboardView?) {
        if (view == null || imeContainer == null) return
        if (!view.isShown || view.width <= 0 || view.height <= 0) return

        view.getLocationInWindow(insetsLocation)
        val kbLeft = insetsLocation[0]
        val kbTop = insetsLocation[1]
        val kbRight = kbLeft + view.width
        val kbBottom = kbTop + view.height

        outInsets.touchableInsets = InputMethodService.Insets.TOUCHABLE_INSETS_REGION
        outInsets.touchableRegion.set(kbLeft, kbTop, kbRight, kbBottom)

        var capTop: Int? = null
        var liftedBandTop = 0
        val capsule = capsuleView
        if (capsule != null && capsule.pillBoundsInView(capsuleRect)) {
            capsule.getLocationInWindow(insetsLocation)
            val capLeft = insetsLocation[0]
            val top = insetsLocation[1]
            capsuleRect.offset(capLeft, top)
            outInsets.touchableRegion.union(capsuleRect)
            capTop = top
            liftedBandTop = capsule.liftedBandTopInView()
        }
        val effectiveTop = computeEffectiveTop(kbTop, capTop, liftedBandTop)
        outInsets.contentTopInsets = effectiveTop
        outInsets.visibleTopInsets = effectiveTop
    }

    companion object {
        internal fun isCapsuleAllowed(settingEnabled: Boolean, inputType: Int?): Boolean {
            if (!settingEnabled) return false
            if (inputType == null) return true
            return !SuggestionEligibility.isPasswordField(inputType)
        }

        internal fun computeEffectiveTop(
            keyboardTop: Int,
            capsuleViewTop: Int?,
            liftedBandTopInView: Int,
        ): Int = if (capsuleViewTop != null) {
            (capsuleViewTop + liftedBandTopInView).coerceAtMost(keyboardTop)
        } else {
            keyboardTop
        }
    }
}
