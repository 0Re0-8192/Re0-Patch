package app.re0.patches.gboard.shared

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.ResourcePatchContext
import app.morphe.patcher.patch.resourcePatch
import app.re0.patches.gboard.shared.Constants.COMPATIBILITY_GBOARD
import org.w3c.dom.Element

private const val SETTINGS_ACTIVITY = "app.re0.extension.gboard.Re0SettingsActivity"
internal const val APP_PACKAGE = "com.google.android.inputmethod.latin"

/** The top screen of the Gboard settings: `xml/settings` and `xml/settings_legacy`. */
private val SETTINGS_SCREENS = listOf("res/B_o.xml", "res/IeH.xml")

/** The header of the themes: the entry of the patches is put after it, and looks like it. */
private const val THEME_HEADER_FRAGMENT = "com.google.android.apps.inputmethod.libs.theme.listing.ThemeListingFragment"

/**
 * One entry "Re0 Patch" at the top of the Gboard settings, opening the screen with the settings of all the
 * patches. Patches with something to set depend on this patch and call [showOnRe0Screen].
 */
internal val re0SettingsPatch = resourcePatch(
    description = "Adds the Re0 Patch screen to the Gboard settings.",
) {
    compatibleWith(COMPATIBILITY_GBOARD)

    dependsOn(extensionPatch)

    execute {
        addActivity(SETTINGS_ACTIVITY, "Re0 Patch")

        for (screen in SETTINGS_SCREENS) {
            document(screen).use { document ->
                val all = document.getElementsByTagName(
                    "com.google.android.libraries.inputmethod.settings.widget.HeaderPreference",
                )
                val theme = (0 until all.length).map { all.item(it) as Element }
                    .singleOrNull { it.getAttribute("android:fragment") == THEME_HEADER_FRAGMENT }
                    ?: throw PatchException("Could not find the theme header in $screen")

                val entry = theme.cloneNode(false) as Element
                entry.removeAttribute("android:fragment")
                entry.removeAttribute("android:summary")
                entry.setAttribute("android:key", "re0_patch")
                entry.setAttribute("android:title", "Re0 Patch")
                if (entry.hasAttribute("android:icon")) {
                    entry.setAttribute("android:icon", "@android:drawable/ic_menu_preferences")
                }
                entry.appendChild(
                    document.createElement("intent").apply {
                        setAttribute("android:targetPackage", APP_PACKAGE)
                        setAttribute("android:targetClass", SETTINGS_ACTIVITY)
                    },
                )
                theme.parentNode.insertBefore(entry, theme.nextSibling)
            }
        }
    }
}

/** Adds an activity of the extension to the manifest, in the colors of the system and of the dark mode. */
internal fun ResourcePatchContext.addActivity(name: String, label: String) {
    document("AndroidManifest.xml").use { document ->
        val application = document.getElementsByTagName("application").item(0) as Element
        application.appendChild(
            document.createElement("activity").apply {
                setAttribute("android:name", name)
                setAttribute("android:exported", "false")
                setAttribute("android:label", label)
                // The screens are made of plain views, so they do not need the theme of Gboard.
                setAttribute("android:theme", "@android:style/Theme.DeviceDefault.DayNight")
                setAttribute(
                    "android:configChanges",
                    "orientation|screenSize|smallestScreenSize|screenLayout|keyboardHidden|density",
                )
            },
        )
    }
}

/** Shows the section of [feature] on the Re0 Patch screen (see Re0SettingsActivity). */
internal fun ResourcePatchContext.showOnRe0Screen(feature: String) {
    document("AndroidManifest.xml").use { document ->
        val activities = document.getElementsByTagName("activity")
        val screen = (0 until activities.length).map { activities.item(it) as Element }
            .singleOrNull { it.getAttribute("android:name") == SETTINGS_ACTIVITY }
            ?: throw PatchException("The Re0 Patch screen is not in the manifest")
        screen.appendChild(
            document.createElement("meta-data").apply {
                setAttribute("android:name", "re0.$feature")
                setAttribute("android:value", "true")
            },
        )
    }
}
