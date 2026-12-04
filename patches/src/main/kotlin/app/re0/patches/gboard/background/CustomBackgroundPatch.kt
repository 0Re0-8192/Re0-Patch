package app.re0.patches.gboard.background

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.re0.patches.gboard.shared.Constants.COMPATIBILITY_GBOARD
import app.re0.patches.gboard.shared.addActivity
import app.re0.patches.gboard.shared.extensionPatch
import app.re0.patches.gboard.shared.re0SettingsPatch
import app.re0.patches.gboard.shared.showOnRe0Screen
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod

private const val EXTENSION_CLASS = "Lapp/re0/extension/gboard/BackgroundMedia;"

/**
 * The view behind the keys that has the background of the theme (the tag ".keyboard-background").
 * It fills the keyboard, so the video or the image goes in it.
 */
private const val THEME_BACKGROUND_VIEW_CLASS = "Lcom/google/android/libraries/inputmethod/widgets/ShrinkableFrameView;"

private val pickerResourcesPatch = resourcePatch(
    description = "Adds the picker activity to the manifest, and its entry to the Re0 Patch screen.",
) {
    compatibleWith(COMPATIBILITY_GBOARD)

    dependsOn(re0SettingsPatch)

    execute {
        addActivity("app.re0.extension.gboard.BackgroundPickerActivity", "背景の動画・画像")
        showOnRe0Screen("background")
    }
}

@Suppress("unused")
val customBackgroundPatch = bytecodePatch(
    name = "Video and image background",
    description = "Plays a video or shows an image (GIF, photo) behind the keys of the keyboard. For each of the " +
        "two screens of a foldable phone, the part that is shown can be set, and the picture is not shrunk " +
        "or compressed like the theme background. The picker is on the Re0 Patch screen of Gboard settings.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_GBOARD)

    dependsOn(extensionPatch, pickerResourcesPatch)

    execute {
        val view = mutableClassDefBy(THEME_BACKGROUND_VIEW_CLASS)

        val attached = view.methods.singleOrNull { it.name == "onAttachedToWindow" && it.parameterTypes.isEmpty() }
        if (attached != null) {
            attached.addInstructions(0, "invoke-static { p0 }, $EXTENSION_CLASS->onAttached(Landroid/view/View;)V")
            return@execute
        }

        val superClass = view.superclass ?: throw PatchException("$THEME_BACKGROUND_VIEW_CLASS has no superclass")
        view.methods.add(
            ImmutableMethod(
                view.type, "onAttachedToWindow", listOf(), "V", AccessFlags.PROTECTED.value, null, null,
                MutableMethodImplementation(1),
            ).toMutable().apply {
                addInstructions(
                    0,
                    """
                        invoke-super { p0 }, $superClass->onAttachedToWindow()V
                        invoke-static { p0 }, $EXTENSION_CLASS->onAttached(Landroid/view/View;)V
                        return-void
                    """,
                )
            },
        )
    }
}
