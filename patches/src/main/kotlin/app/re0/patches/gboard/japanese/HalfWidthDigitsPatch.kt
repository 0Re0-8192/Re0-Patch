package app.re0.patches.gboard.japanese

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import app.re0.patches.gboard.shared.Constants.COMPATIBILITY_GBOARD
import app.re0.patches.gboard.shared.extensionPatch
import app.re0.patches.gboard.shared.re0SettingsPatch
import app.re0.patches.gboard.shared.showOnRe0Screen
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val EXTENSION_CLASS = "Lapp/re0/extension/gboard/JapaneseDigitsPatch;"

private val addSettingsSwitchPatch = resourcePatch(
    description = "Adds the half width digits switch to the Re0 Patch screen.",
) {
    compatibleWith(COMPATIBILITY_GBOARD)

    dependsOn(re0SettingsPatch)

    execute {
        showOnRe0Screen("half_width_digits")
    }
}

@Suppress("unused")
val halfWidthDigitsPatch = bytecodePatch(
    name = "Half-width digits in Japanese input",
    description = "Digits typed in Japanese input are half width from the start. " +
        "The switch is on the Re0 Patch screen of Gboard settings.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_GBOARD)

    dependsOn(extensionPatch, addSettingsSwitchPatch)

    execute {
        val method = EvalCommandFingerprint.method
        val callIndex = EvalCommandFingerprint.instructionMatches.first().index

        val call = method.getInstruction(callIndex) as? FiveRegisterInstruction
            ?: throw PatchException("Unexpected MozcJni.evalCommand call")
        val commandRegister = call.registerC
        // The non range form of invoke can only use the registers up to v15.
        if (commandRegister > 15) {
            throw PatchException("The command register v$commandRegister is out of range")
        }

        val resultInstruction = method.getInstruction(callIndex + 1)
        if (resultInstruction.opcode != Opcode.MOVE_RESULT_OBJECT) {
            throw PatchException("Unexpected instruction after MozcJni.evalCommand: ${resultInstruction.opcode}")
        }
        val outputRegister = (resultInstruction as OneRegisterInstruction).registerA
        if (outputRegister > 15) {
            throw PatchException("The output register v$outputRegister is out of range")
        }

        // Pass the serialized output of the engine through the extension, right after it is received.
        // Added first, because the other injection shifts the instruction index.
        method.addInstructions(
            callIndex + 2,
            """
                invoke-static { v$outputRegister }, $EXTENSION_CLASS->adjustOutput([B)[B
                move-result-object v$outputRegister
            """,
        )

        // Pass the serialized command through the extension, right before it is sent to the engine.
        method.addInstructions(
            callIndex,
            """
                invoke-static { v$commandRegister }, $EXTENSION_CLASS->adjustCommand([B)[B
                move-result-object v$commandRegister
            """,
        )
    }
}
