package app.re0.patches.gboard.keyboard

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.util.smali.ExternalLabel
import app.re0.patches.gboard.shared.Constants.COMPATIBILITY_GBOARD
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

/**
 * The key code of the key that pastes the clipboard. Gboard reads a key code it has no name for as a number, and no
 * part of Gboard uses this one.
 */
internal const val PASTE_KEY_CODE = -19801

/** Gboard's own event that commits the text being composed, which its clipboard sends before it pastes. */
private const val FINISH_INLINE_COMPOSING = -10090

/** android.R.id.paste */
private const val ANDROID_ID_PASTE = 0x1020022

private const val INPUT_METHOD_SERVICE = "Landroid/inputmethodservice/InputMethodService;"

/** The calls of the service's event method that the hook uses. */
private class EventCalls(
    /** The event's first key data: `KeyData event.getKeyData()`. */
    val keyData: MethodReference,
    /** The input connection the service hands the events nobody handled to: `service.getInputConnection()`. */
    val connection: MethodReference,
)

/**
 * GoogleInputMethodService.handleEvent(Event): every event of the keyboards goes here first.
 *
 * ```
 * checkUiThread("Expected in UI thread, but not.");
 * if (preprocess(event) || event.getKeyData() == null) return;
 * getInputConnection().sendEvent(event);
 * ```
 */
private object ServiceEventFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("L"),
    strings = listOf("Expected in UI thread, but not."),
    custom = { method, classDef -> classDef.superclass == INPUT_METHOD_SERVICE && eventCalls(method, classDef) != null },
)

private fun Int.has(flag: AccessFlags) = (this and flag.value) != 0

private fun Method.methodCalls() = (implementation?.instructions ?: emptyList()).mapNotNull { instruction ->
    ((instruction as? ReferenceInstruction)?.reference as? MethodReference)?.let { instruction.opcode to it }
}

private fun eventCalls(method: Method, classDef: ClassDef): EventCalls? {
    val event = method.parameterTypes.singleOrNull()?.toString() ?: return null
    val calls = method.methodCalls()
    val keyData = calls.singleOrNull { (opcode, call) ->
        opcode == Opcode.INVOKE_VIRTUAL && call.definingClass == event && call.parameterTypes.isEmpty() &&
            call.returnType.startsWith("L")
    }?.second ?: return null
    val send = calls.singleOrNull { (opcode, call) ->
        opcode == Opcode.INVOKE_INTERFACE && call.returnType == "V" && call.parameterTypes.map { it.toString() } == listOf(event)
    }?.second ?: return null
    val connection = calls.singleOrNull { (opcode, call) ->
        opcode == Opcode.INVOKE_VIRTUAL && call.definingClass == classDef.type && call.parameterTypes.isEmpty() &&
            call.returnType == send.definingClass
    }?.second ?: return null
    return EventCalls(keyData, connection)
}

/**
 * InputConnectionWrapper.performContextMenuAction(int), which Gboard's own paste buttons use.
 */
private object PerformContextMenuActionFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("I"),
    strings = listOf("InputConnectionWrapper.performContextMenuAction"),
)

/**
 * Makes the key with [PASTE_KEY_CODE] paste the clipboard, as the paste button of the text editing panel does: the
 * text being composed is committed first, through the same event Gboard's clipboard sends, and an empty clipboard
 * pastes nothing.
 */
internal val pasteKeyHookPatch = bytecodePatch(
    description = "Lets a key paste the clipboard.",
) {
    compatibleWith(COMPATIBILITY_GBOARD)

    execute {
        val method = ServiceEventFingerprint.method
        val calls = eventCalls(method, ServiceEventFingerprint.classDef)
            ?: throw PatchException("Unexpected code in the event method of the service")
        val event = calls.keyData.definingClass
        val service = calls.connection.definingClass
        val connection = calls.connection.returnType

        // The key code is the only public final int of the key data.
        val keyCode = classDefBy(calls.keyData.returnType).fields.singleOrNull { field ->
            field.type == "I" && !field.accessFlags.has(AccessFlags.STATIC) &&
                field.accessFlags.has(AccessFlags.PUBLIC) && field.accessFlags.has(AccessFlags.FINAL)
        } ?: throw PatchException("Could not find the key code of the key data")

        // static Event Event.create(int keyCode, Object data)
        val create = classDefBy(event).methods.singleOrNull { factory ->
            factory.accessFlags.has(AccessFlags.STATIC) && factory.returnType == event &&
                factory.parameterTypes.map { it.toString() } == listOf("I", "Ljava/lang/Object;")
        } ?: throw PatchException("Could not find the factory of the events")

        val perform = PerformContextMenuActionFingerprint.originalMethod
        if (classDefBy(perform.definingClass).interfaces.none { it == connection }) {
            throw PatchException("performContextMenuAction is not a method of $connection")
        }

        // The method has one register of its own, v0. p1 is reused once the event is known to be the paste key.
        if (method.implementation!!.registerCount - method.parameterTypes.size - 1 < 1) {
            throw PatchException("The event method has no register to use")
        }

        method.addInstructionsWithLabels(
            0,
            """
                invoke-virtual { p1 }, $event->${calls.keyData.name}()${calls.keyData.returnType}
                move-result-object v0
                if-eqz v0, :original
                iget v0, v0, ${keyCode.definingClass}->${keyCode.name}:I
                add-int/lit16 v0, v0, ${-PASTE_KEY_CODE}
                if-nez v0, :original

                const/16 v0, $FINISH_INLINE_COMPOSING
                const/4 p1, 0x0
                invoke-static { v0, p1 }, $event->${create.name}(ILjava/lang/Object;)$event
                move-result-object p1
                invoke-virtual { p0, p1 }, $service->${method.name}($event)V

                invoke-virtual { p0 }, $service->${calls.connection.name}()$connection
                move-result-object p1
                if-eqz p1, :done
                const v0, $ANDROID_ID_PASTE
                invoke-interface { p1, v0 }, $connection->${perform.name}(I)V
                :done
                return-void
            """,
            ExternalLabel("original", method.getInstruction(0)),
        )
    }
}
