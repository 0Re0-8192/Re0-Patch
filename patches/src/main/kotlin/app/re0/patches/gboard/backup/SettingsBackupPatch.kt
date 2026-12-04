package app.re0.patches.gboard.backup

import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import app.re0.patches.gboard.shared.Constants.COMPATIBILITY_GBOARD
import app.re0.patches.gboard.shared.addActivity
import app.re0.patches.gboard.shared.extensionPatch
import app.re0.patches.gboard.shared.re0SettingsPatch
import app.re0.patches.gboard.shared.showOnRe0Screen

private val backupResourcesPatch = resourcePatch(
    description = "Adds the backup activity to the manifest, and its entry to the Re0 Patch screen.",
) {
    compatibleWith(COMPATIBILITY_GBOARD)

    dependsOn(re0SettingsPatch)

    execute {
        addActivity("app.re0.extension.gboard.BackupActivity", "設定の保存")
        showOnRe0Screen("backup")
    }
}

@Suppress("unused")
val settingsBackupPatch = bytecodePatch(
    name = "Settings backup",
    description = "Saves the Gboard settings, the theme, the word list, the clipboard, the learning of Mozc and " +
        "karukan, and the Re0 background to a file, and reads them back, so they survive a reinstall. " +
        "It is on the Re0 Patch screen of Gboard settings.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_GBOARD)

    dependsOn(extensionPatch, backupResourcesPatch)

    execute {
        // The activity is in the extension, and the entry is added by the resource patch.
    }
}
