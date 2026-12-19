package dev.armbat.a8

import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.formats.Instruction21c
import com.android.tools.smali.dexlib2.iface.instruction.formats.Instruction35c
import com.android.tools.smali.dexlib2.iface.instruction.formats.Instruction3rc
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction21c
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction35c
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction3rc
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableTypeReference

/**
 * The game's own calls that are pointed somewhere else, applied while the
 * container rewrites the archive's dex (GuestDex.rewrite) and only for [A8.PACKAGE].
 *
 * Every rule swaps one call for a call with the same registers, so no code
 * moves and no branch changes. Every call of a method named here is meant, so
 * matching the call is as precise as matching the method.
 */
object A8Dex {
    /** Part of the dex cache key: raise it whenever a rule changes. */
    const val VERSION = 4

    private const val GUEST = "Ldev/armbat/a8/A8Guest;"
    private const val HOST_TOAST = "Ldev/armbat/a8/HostToast;"
    private const val TOAST = "Landroid/widget/Toast;"
    private const val CONTEXT = "Landroid/content/Context;"
    private const val ACTIVITY = "Landroid/app/Activity;"
    private const val INTENT = "Landroid/content/Intent;"

    private class Rule(
        val owner: String,
        val name: String,
        val parameters: List<String>,
        val helper: String,
        val helperParameters: List<String>,
        val returnType: String,
    )

    private val rules = listOf(
        // Toasts under the container's package (A8Guest.makeText).
        Rule(TOAST, "makeText", listOf(CONTEXT, "Ljava/lang/CharSequence;", "I"),
            "makeText", listOf(CONTEXT, "Ljava/lang/CharSequence;", "I"), TOAST),
        Rule(TOAST, "makeText", listOf(CONTEXT, "I", "I"),
            "makeText", listOf(CONTEXT, "I", "I"), TOAST),
        // The mod's launcher: finish() instead of finishAffinity().
        Rule("Lcom/saveload/A8R/MainActivity;", "finishAffinity", emptyList(),
            "finishAffinity", listOf(ACTIVITY), "V"),
        // Game.onCreate starts the installer one main-loop turn later.
        Rule("Lcom/gameloft/android/HEP/GloftA8HP/Game;", "startActivityForResult", listOf(INTENT, "I"),
            "startActivityForResult", listOf(ACTIVITY, INTENT, "I"), "V"),
        // GameInstaller: the mod's info box that ends the game.
        Rule("Lcom/saveload/A8R/DU;", "aTKQ6MGhy5avAzmiSN7s", listOf(CONTEXT),
            "infoBox", listOf(CONTEXT), "V"),
        // The mod's unzip, which never closes the archives it then deletes.
        Rule("Lcom/saveload/A8R/MainActivity;", "EGnGnoFwzNQhHc2QhA1z", listOf("Ljava/lang/String;", "Ljava/lang/String;"),
            "unzip", listOf("Ljava/lang/String;", "Ljava/lang/String;"), "V"),
        // Where the mod finds the files packed in its own APK.
        Rule("Landroid/app/ActivityThread;", "currentApplication", emptyList(),
            "currentApplication", emptyList(), "Landroid/app/Application;"),
        // Calligraphy and the hidden LayoutInflater field.
        Rule("Luk/co/chrisjenx/calligraphy/ReflectionUtils;", "getValue",
            listOf("Ljava/lang/reflect/Field;", "Ljava/lang/Object;"),
            "getValue", listOf("Ljava/lang/reflect/Field;", "Ljava/lang/Object;"), "Ljava/lang/Object;"),
        Rule("Luk/co/chrisjenx/calligraphy/ReflectionUtils;", "setValue",
            listOf("Ljava/lang/reflect/Field;", "Ljava/lang/Object;", "Ljava/lang/Object;"),
            "setValue", listOf("Ljava/lang/reflect/Field;", "Ljava/lang/Object;", "Ljava/lang/Object;"), "V"),
    )

    fun rewrite(instruction: Instruction): Instruction? {
        if (instruction is Instruction21c && instruction.opcode == Opcode.NEW_INSTANCE) {
            if ((instruction.reference as? TypeReference)?.type == TOAST) {
                return ImmutableInstruction21c(
                    Opcode.NEW_INSTANCE,
                    instruction.registerA,
                    ImmutableTypeReference(HOST_TOAST),
                )
            }
            return null
        }
        val reference = (instruction as? ReferenceInstruction)?.reference as? MethodReference ?: return null
        if (reference.definingClass == TOAST && reference.name == "<init>" &&
            reference.parameterTypes.map { it.toString() } == listOf(CONTEXT)
        ) {
            // The matching constructor of the replaced new-instance.
            return withReference(instruction, ImmutableMethodReference(HOST_TOAST, "<init>", listOf(CONTEXT), "V"), keepOpcode = true)
        }
        val rule = rules.firstOrNull {
            it.owner == reference.definingClass && it.name == reference.name &&
                reference.parameterTypes.map { type -> type.toString() } == it.parameters &&
                reference.returnType == it.returnType
        } ?: return null
        val target = ImmutableMethodReference(GUEST, rule.helper, rule.helperParameters, rule.returnType)
        return withReference(instruction, target, keepOpcode = false)
    }

    private fun withReference(instruction: Instruction, target: MethodReference, keepOpcode: Boolean): Instruction? =
        when (instruction) {
            is Instruction35c -> ImmutableInstruction35c(
                if (keepOpcode) instruction.opcode else Opcode.INVOKE_STATIC,
                instruction.registerCount,
                instruction.registerC,
                instruction.registerD,
                instruction.registerE,
                instruction.registerF,
                instruction.registerG,
                target,
            )
            is Instruction3rc -> ImmutableInstruction3rc(
                if (keepOpcode) instruction.opcode else Opcode.INVOKE_STATIC_RANGE,
                instruction.startRegister,
                instruction.registerCount,
                target,
            )
            else -> null
        }
}
