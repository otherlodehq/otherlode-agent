package dev.otherlode.instrumentation.branch

import dev.otherlode.export.ConditionPart
import dev.otherlode.export.ConditionPartKind
import dev.otherlode.instrumentation.branch.ConditionFingerprinter.Insn
import net.bytebuddy.jar.asm.ClassReader
import net.bytebuddy.jar.asm.ClassVisitor
import net.bytebuddy.jar.asm.Handle
import net.bytebuddy.jar.asm.Label
import net.bytebuddy.jar.asm.MethodVisitor
import net.bytebuddy.jar.asm.Opcodes
import net.bytebuddy.jar.asm.Type

internal object SwitchLowering {
    class Reading(
        val lowering: List<Int>,
        val rebuilt: Int?,
        val caseLabels: List<ConditionPart>,
        val throwingDefault: Boolean,
        val caseChecks: List<CaseCheck>,
        val subjectEnd: Int,
        val kindToken: String,
        val enumClass: String? = null,
    )

    class CaseCheck(
        val jump: Int,
        val literal: String,
        val fallsThroughWhenEqual: Boolean,
        val collisionOnly: Boolean = false,
    )

    class Scan(
        val readings: List<Reading>,
        val unreadCollisions: List<CaseCheck>,
    )

    fun scan(
        insns: List<Insn>,
        indexOfLabel: Map<Label, Int>,
        depthAt: IntArray,
        enumMappings: EnumSwitchMappings,
        isCompilerTemp: (slot: Int, instructionIndex: Int) -> Boolean = { _, _ -> false },
    ): Scan {
        val code = Code(insns, indexOfLabel, depthAt)
        val readings = mutableListOf<Reading>()
        val unreadCollisions = mutableListOf<CaseCheck>()
        for (index in insns.indices) {
            if (insns[index] !is Insn.TableSwitch && insns[index] !is Insn.LookupSwitch) continue
            val reading =
                code.javacString(index)
                    ?: code.hashMatch(index)
                    ?: code.enumMapping(index, enumMappings)
                    ?: code.bootstrapSwitch(index)
            if (reading != null) {
                readings += reading
            } else {
                unreadCollisions += code.unreadStringBuckets(index, isCompilerTemp)
            }
        }
        return Scan(readings, unreadCollisions)
    }

    fun subjectBoxingJumps(
        insns: List<Insn>,
        indexOfLabel: Map<Label, Int>,
    ): List<Int> {
        fun target(
            index: Int,
            opcode: Int,
        ): Int? = (insns[index] as? Insn.Jump)?.takeIf { it.opcode == opcode }?.let { indexOfLabel[it.target] }

        return (BOXED_SUBJECT_LENGTH until insns.size)
            .filter { call ->
                val helper = insns[call] as? Insn.MethodCall
                val box = insns[call - 1] as? Insn.MethodCall
                helper != null && isThrowNoWhenBranch(helper.owner, helper.name) &&
                    box != null && isCoroutineBooleanBox(box.owner, box.name, box.descriptor) &&
                    insns[call - 2] == Insn.Plain(Opcodes.ICONST_0) && target(call - 3, Opcodes.GOTO) == call - 1 &&
                    insns[call - 4] == Insn.Plain(Opcodes.ICONST_1) && target(call - 5, Opcodes.IFEQ) == call - 2 &&
                    (insns[call - 6] as? Insn.Var)?.opcode == Opcodes.ILOAD
            }.map { it - 5 }
    }

    fun isCoroutineBooleanBox(
        ownerInternalName: String,
        methodName: String,
        descriptor: String,
    ): Boolean =
        ownerInternalName.endsWith(COROUTINE_BOXING_SUFFIX) && methodName == "boxBoolean" && descriptor == "(Z)Ljava/lang/Boolean;"

    fun switchesOnStringHashCode(
        insns: List<Insn>,
        index: Int,
    ): Boolean = insns.getOrNull(index - 1) == STRING_HASH_CODE

    fun isThrowNoWhenBranch(
        ownerInternalName: String,
        methodName: String,
    ): Boolean = ownerInternalName.endsWith(THROW_NO_WHEN_BRANCH_SUFFIX) && methodName == "throwNoWhenBranchMatchedException"

    fun isEnumMapRead(insn: Insn): Boolean =
        insn is Insn.Field &&
            insn.opcode == Opcodes.GETSTATIC &&
            insn.descriptor == "[I" &&
            (insn.name.startsWith(JAVAC_MAP_PREFIX) || insn.name.startsWith(KOTLIN_MAP_PREFIX))

    private class CaseEntry(
        val key: Int,
        val target: Label,
    )

    private class Code(
        val insns: List<Insn>,
        val indexOfLabel: Map<Label, Int>,
        val depthAt: IntArray,
    ) {
        private fun at(label: Label): Int? = indexOfLabel[label]

        private fun varAt(
            index: Int,
            opcode: Int,
        ): Int? = (insns.getOrNull(index) as? Insn.Var)?.takeIf { it.opcode == opcode }?.varIndex

        private fun jumpAt(
            index: Int,
            vararg opcodes: Int,
        ): Insn.Jump? = (insns.getOrNull(index) as? Insn.Jump)?.takeIf { it.opcode in opcodes }

        private fun plainAt(
            index: Int,
            opcode: Int,
        ): Boolean = insns.getOrNull(index) == Insn.Plain(opcode)

        private fun intAt(index: Int): Int? =
            when (val insn = insns.getOrNull(index)) {
                is Insn.Plain -> if (insn.opcode in Opcodes.ICONST_M1..Opcodes.ICONST_5) insn.opcode - Opcodes.ICONST_0 else null
                is Insn.IntOperand -> if (insn.opcode == Opcodes.BIPUSH || insn.opcode == Opcodes.SIPUSH) insn.operand else null
                is Insn.Ldc -> insn.value as? Int
                else -> null
            }

        private fun isSwitch(index: Int): Boolean = insns.getOrNull(index).let { it is Insn.TableSwitch || it is Insn.LookupSwitch }

        private fun defaultOf(switch: Int): Label =
            when (val insn = insns[switch]) {
                is Insn.TableSwitch -> insn.dflt
                is Insn.LookupSwitch -> insn.dflt
                else -> error("not a switch")
            }

        private fun casesOf(switch: Int): List<CaseEntry> =
            when (val insn = insns[switch]) {
                is Insn.TableSwitch -> {
                    insn.labels.indices.filter { insn.labels[it] !== insn.dflt }.map {
                        CaseEntry(
                            insn.min + it,
                            insn.labels[it],
                        )
                    }
                }

                is Insn.LookupSwitch -> {
                    insn.labels.indices.filter { insn.labels[it] !== insn.dflt }.map {
                        CaseEntry(
                            insn.keys[it],
                            insn.labels[it],
                        )
                    }
                }

                else -> {
                    error("not a switch")
                }
            }

        private fun isStringHashCode(index: Int): Boolean = insns.getOrNull(index) == STRING_HASH_CODE

        private fun equalsCheckAt(
            index: Int,
            temp: Int,
        ): Pair<String, Insn.Jump>? {
            val literal =
                when {
                    varAt(index, Opcodes.ALOAD) == temp -> (insns.getOrNull(index + 1) as? Insn.Ldc)?.value as? String
                    varAt(index + 1, Opcodes.ALOAD) == temp -> (insns.getOrNull(index) as? Insn.Ldc)?.value as? String
                    else -> null
                } ?: return null
            val call = insns.getOrNull(index + 2) as? Insn.MethodCall ?: return null
            val isEquals =
                call.opcode == Opcodes.INVOKEVIRTUAL &&
                    (call.owner == STRING_OWNER || call.owner == OBJECT_OWNER) &&
                    call.name == "equals" &&
                    call.descriptor == "(Ljava/lang/Object;)Z"
            if (!isEquals) return null
            val jump = jumpAt(index + 3, Opcodes.IFEQ, Opcodes.IFNE) ?: return null
            return literal to jump
        }

        fun javacString(hash: Int): Reading? {
            if (!isStringHashCode(hash - 1)) return null
            val temp = varAt(hash - 2, Opcodes.ALOAD) ?: return null
            val indexVar = varAt(hash - 3, Opcodes.ISTORE) ?: return null
            if (intAt(hash - 4) != -1 || varAt(hash - 5, Opcodes.ASTORE) != temp) return null
            val join = at(defaultOf(hash)) ?: return null
            if (varAt(join, Opcodes.ILOAD) != indexVar || !isSwitch(join + 1)) return null
            val indexSwitch = join + 1

            val lowering = mutableListOf(hash)
            val literalByIndex = HashMap<Int, String>()
            for (entry in casesOf(hash)) {
                var position = at(entry.target) ?: return null
                while (true) {
                    val (literal, jump) = equalsCheckAt(position, temp) ?: return null
                    if (varAt(position, Opcodes.ALOAD) != temp || jump.opcode != Opcodes.IFEQ) return null
                    if (literal.hashCode() != entry.key) return null
                    val caseIndex = intAt(position + 4) ?: return null
                    if (varAt(position + 5, Opcodes.ISTORE) != indexVar) return null
                    val after = position + 6
                    val joins = after == join || (jumpAt(after, Opcodes.GOTO)?.let { at(it.target) } == join)
                    if (!joins || literalByIndex.put(caseIndex, literal) != null) return null
                    lowering += position + 3
                    val next = at(jump.target) ?: return null
                    if (next == join) break
                    position = next
                }
            }
            val labels = casesOf(indexSwitch).map { ConditionPart(ConditionPartKind.STRING_LITERAL, literalByIndex[it.key] ?: return null) }
            return Reading(lowering, indexSwitch, labels, throwsOnly(indexSwitch), emptyList(), hash - 5, "STRING-SWITCH")
        }

        fun hashMatch(hash: Int): Reading? {
            if (!isStringHashCode(hash - 1)) return null
            val temp = varAt(hash - 2, Opcodes.ALOAD) ?: return null
            val defaultIndex = at(defaultOf(hash)) ?: return null
            val lowering = mutableListOf<Int>()
            val store =
                when {
                    varAt(hash - 3, Opcodes.ASTORE) == temp -> {
                        hash - 3
                    }

                    jumpAt(hash - 3, Opcodes.IFNULL)?.let { at(it.target) } == defaultIndex &&
                        varAt(hash - 4, Opcodes.ALOAD) == temp &&
                        varAt(hash - 5, Opcodes.ASTORE) == temp -> {
                        lowering += hash - 3
                        hash - 5
                    }

                    jumpAt(hash - 3, Opcodes.GOTO)?.let { at(it.target) } == hash &&
                        intAt(hash - 4) == 0 &&
                        jumpAt(hash - 5, Opcodes.IFNONNULL)?.let { at(it.target) } == hash - 2 &&
                        varAt(hash - 6, Opcodes.ALOAD) == temp &&
                        varAt(hash - 7, Opcodes.ASTORE) == temp -> {
                        lowering += hash - 5
                        hash - 7
                    }

                    else -> {
                        return null
                    }
                }
            lowering += hash

            val checks = mutableListOf<CaseCheck>()
            val literals = HashSet<String>()
            for (entry in casesOf(hash)) {
                var position = at(entry.target) ?: return null
                var check = equalsCheckAt(position, temp) ?: return null
                while (true) {
                    val (literal, jump) = check
                    if (literal.hashCode() != entry.key || !literals.add(literal)) return null
                    val next = if (jump.opcode == Opcodes.IFNE) position + 4 else at(jump.target) ?: return null
                    val following = equalsCheckAt(next, temp)
                    checks +=
                        CaseCheck(
                            position + 3,
                            literal,
                            fallsThroughWhenEqual = jump.opcode == Opcodes.IFEQ,
                            collisionOnly = following == null && throughGotos(next).let { it != null && it == throughGotos(defaultIndex) },
                        )
                    check = following ?: break
                    position = next
                }
            }
            return Reading(lowering, null, emptyList(), false, checks, store, "STRING-MATCH")
        }

        fun unreadStringBuckets(
            hash: Int,
            isCompilerTemp: (slot: Int, instructionIndex: Int) -> Boolean,
        ): List<CaseCheck> {
            if (!isStringHashCode(hash - 1)) return emptyList()
            val temp = varAt(hash - 2, Opcodes.ALOAD) ?: return emptyList()
            if (!isCompilerTemp(temp, hash - 2)) return emptyList()
            val lasts = mutableListOf<CaseCheck>()
            for (entry in casesOf(hash)) {
                var position = at(entry.target) ?: return emptyList()
                var check = equalsCheckAt(position, temp) ?: return emptyList()
                var length = 0
                while (true) {
                    if (++length > MAX_BUCKET_CHAIN) return emptyList()
                    val (literal, jump) = check
                    if (literal.hashCode() != entry.key) return emptyList()
                    val next = if (jump.opcode == Opcodes.IFNE) position + 4 else at(jump.target) ?: return emptyList()
                    val following = equalsCheckAt(next, temp)
                    if (following == null) {
                        lasts += CaseCheck(position + 3, literal, fallsThroughWhenEqual = jump.opcode == Opcodes.IFEQ, collisionOnly = true)
                        break
                    }
                    check = following
                    position = next
                }
            }
            return lasts
        }

        private fun throughGotos(index: Int): Int? {
            var current = index
            repeat(MAX_GOTO_CHAIN) {
                if (isCoverageProbe(current)) current += COVERAGE_PROBE_LENGTH
                val goto = jumpAt(current, Opcodes.GOTO) ?: return current
                current = at(goto.target) ?: return null
            }
            return null
        }

        private fun isCoverageProbe(index: Int): Boolean =
            varAt(index, Opcodes.ALOAD) != null &&
                intAt(index + 1) != null &&
                intAt(index + 2) == 1 &&
                plainAt(index + 3, Opcodes.BASTORE)

        fun enumMapping(
            switch: Int,
            enumMappings: EnumSwitchMappings,
        ): Reading? {
            if (!plainAt(switch - 1, Opcodes.IALOAD)) return null
            val ordinal = insns.getOrNull(switch - 2) as? Insn.MethodCall ?: return null
            if (ordinal.opcode != Opcodes.INVOKEVIRTUAL || ordinal.name != "ordinal" || ordinal.descriptor != "()I") return null
            val enumClass = ordinal.owner

            val lowering = mutableListOf<Int>()
            var nullable = false
            val mapIndex: Int
            val subjectEnd: Int
            if (plainAt(switch - 3, Opcodes.SWAP)) {
                mapIndex = switch - 4
                if (!isMapField(mapIndex, KOTLIN_MAP_OWNER_SUFFIX, KOTLIN_MAP_PREFIX)) return null
                val nullCheck = mapIndex - 4
                val hasNullCheck =
                    jumpAt(mapIndex - 1, Opcodes.GOTO)?.let { at(it.target) } == switch &&
                        intAt(mapIndex - 2) == -1 &&
                        plainAt(mapIndex - 3, Opcodes.POP) &&
                        jumpAt(nullCheck, Opcodes.IFNONNULL)?.let { at(it.target) } == mapIndex &&
                        plainAt(nullCheck - 1, Opcodes.DUP)
                if (hasNullCheck) {
                    lowering += nullCheck
                    nullable = true
                    val load = nullCheck - 2
                    val stored = varAt(load, Opcodes.ALOAD)
                    val isThrownSubject =
                        stored != null && varAt(load - 1, Opcodes.ASTORE) == stored &&
                            throwsNoBranchFor(defaultOf(switch)) == stored
                    subjectEnd = if (isThrownSubject) load - 1 else nullCheck - 1
                } else {
                    subjectEnd = mapIndex
                }
            } else if (isMapField(switch - 4, KOTLIN_MAP_OWNER_SUFFIX, KOTLIN_MAP_PREFIX)) {
                mapIndex = switch - 4
                val stored = varAt(switch - 3, Opcodes.ALOAD) ?: return null
                if (varAt(mapIndex - 1, Opcodes.ASTORE) != stored) return null
                subjectEnd = mapIndex - 1
            } else {
                val depth = depthAt.getOrNull(switch - 2) ?: return null
                if (depth < 2) return null
                mapIndex = (switch - 3 downTo 0).firstOrNull { depthAt[it] == depth - 2 && depthAt[it + 1] == depth - 1 } ?: return null
                if (!isMapField(mapIndex, "", JAVAC_MAP_PREFIX)) return null
                if ((mapIndex + 1 until switch - 2).any { depthAt[it] < depth - 1 }) return null
                subjectEnd = switch - 2
            }

            val map = insns[mapIndex] as Insn.Field
            val mapping = enumMappings.of(map.owner)[map.name] ?: return null
            if (mapping.enumInternalName != enumClass) return null
            val labels =
                casesOf(switch).map {
                    val name = if (it.key == -1 && nullable) NULL_LABEL else mapping.constantsByValue[it.key] ?: return null
                    ConditionPart(ConditionPartKind.CODE, name)
                }
            return Reading(lowering, switch, labels, throwsOnly(switch), emptyList(), subjectEnd, "ENUM-SWITCH $enumClass", enumClass)
        }

        private fun isMapField(
            index: Int,
            ownerSuffix: String,
            namePrefix: String,
        ): Boolean {
            val field = insns.getOrNull(index) as? Insn.Field ?: return false
            return field.opcode == Opcodes.GETSTATIC && field.descriptor == "[I" && field.name.startsWith(namePrefix) &&
                field.owner.endsWith(ownerSuffix)
        }

        fun bootstrapSwitch(switch: Int): Reading? {
            val call = insns.getOrNull(switch - 1) as? Insn.InvokeDynamic ?: return null
            val bootstrap = call.bootstrapMethod
            if (bootstrap.owner != SWITCH_BOOTSTRAPS || call.name != bootstrap.name) return null
            val isEnumSwitch =
                when (bootstrap.name) {
                    "typeSwitch" -> false
                    "enumSwitch" -> true
                    else -> return null
                }
            if (Type.getArgumentTypes(call.descriptor).size != 2 || !call.descriptor.endsWith("I)I")) return null
            val restart = varAt(switch - 2, Opcodes.ILOAD) ?: return null
            val temp = varAt(switch - 3, Opcodes.ALOAD) ?: return null
            if (varAt(switch - 4, Opcodes.ISTORE) != restart || intAt(switch - 5) != 0) return null
            if (varAt(switch - 6, Opcodes.ASTORE) != temp) return null

            val arguments = call.bootstrapMethodArguments
            val labels =
                casesOf(switch).map { entry ->
                    if (entry.key == -1) return@map ConditionPart(ConditionPartKind.CODE, NULL_LABEL)
                    when (val argument = arguments.getOrNull(entry.key)) {
                        is Type -> ConditionPart(ConditionPartKind.CODE, simpleName(argument) ?: return null)
                        is String -> ConditionPart(if (isEnumSwitch) ConditionPartKind.CODE else ConditionPartKind.STRING_LITERAL, argument)
                        is Int -> if (isEnumSwitch) return null else ConditionPart(ConditionPartKind.CODE, argument.toString())
                        else -> return null
                    }
                }
            return Reading(emptyList(), switch, labels, throwsOnly(switch), emptyList(), switch - 6, "PATTERN-SWITCH ${bootstrap.name}")
        }

        private fun throwsOnly(switch: Int): Boolean {
            if (throwsNoBranchFor(defaultOf(switch)) != null) return true
            val start = at(defaultOf(switch)) ?: return false
            val created = (insns.getOrNull(start) as? Insn.TypeOp)?.takeIf { it.opcode == Opcodes.NEW }?.type ?: return false
            if (!plainAt(start + 1, Opcodes.DUP)) return false
            val (constructor, descriptor) =
                when {
                    created == MATCH_EXCEPTION -> {
                        if (!plainAt(start + 2, Opcodes.ACONST_NULL) || !plainAt(start + 3, Opcodes.ACONST_NULL)) return false
                        start + 4 to "(Ljava/lang/String;Ljava/lang/Throwable;)V"
                    }

                    created == INCOMPATIBLE_CLASS_CHANGE || created.endsWith(NO_WHEN_BRANCH_SUFFIX) -> {
                        start + 2 to "()V"
                    }

                    else -> {
                        return false
                    }
                }
            return insns.getOrNull(constructor) == Insn.MethodCall(Opcodes.INVOKESPECIAL, created, "<init>", descriptor) &&
                plainAt(constructor + 1, Opcodes.ATHROW)
        }

        private fun throwsNoBranchFor(target: Label): Int? {
            val start = at(target) ?: return null
            val subject = varAt(start, Opcodes.ALOAD) ?: return null
            val helper = insns.getOrNull(start + 1) as? Insn.MethodCall ?: return null
            return subject.takeIf {
                helper.opcode == Opcodes.INVOKESTATIC && isThrowNoWhenBranch(helper.owner, helper.name) &&
                    helper.descriptor == "(Ljava/lang/Object;)Ljava/lang/Void;"
            }
        }

        private fun simpleName(type: Type): String? =
            when (type.sort) {
                Type.OBJECT -> {
                    type.internalName
                        .substringAfterLast('/')
                        .substringAfterLast('$')
                        .takeIf { it.isNotEmpty() }
                }

                Type.ARRAY -> {
                    simpleName(type.elementType)?.let { it + "[]".repeat(type.dimensions) }
                }

                else -> {
                    null
                }
            }
    }

    private const val MAX_GOTO_CHAIN = 8

    private const val BOXED_SUBJECT_LENGTH = 6
    private const val COROUTINE_BOXING_SUFFIX = "/coroutines/jvm/internal/Boxing"

    private const val MAX_BUCKET_CHAIN = 1000

    private const val COVERAGE_PROBE_LENGTH = 4
    private const val STRING_OWNER = "java/lang/String"
    private val STRING_HASH_CODE = Insn.MethodCall(Opcodes.INVOKEVIRTUAL, STRING_OWNER, "hashCode", "()I")
    private const val OBJECT_OWNER = "java/lang/Object"
    private const val SWITCH_BOOTSTRAPS = "java/lang/runtime/SwitchBootstraps"
    private const val MATCH_EXCEPTION = "java/lang/MatchException"
    private const val INCOMPATIBLE_CLASS_CHANGE = "java/lang/IncompatibleClassChangeError"

    // Matched by suffix because the shaded jar relocates `kotlin/` in string literals.
    private const val NO_WHEN_BRANCH_SUFFIX = "/NoWhenBranchMatchedException"
    private const val THROW_NO_WHEN_BRANCH_SUFFIX = "/ThrowNoWhenBranchMatchedExceptionKt"
    private const val JAVAC_MAP_PREFIX = "\$SwitchMap\$"
    private const val KOTLIN_MAP_PREFIX = "\$EnumSwitchMapping\$"
    private const val KOTLIN_MAP_OWNER_SUFFIX = "\$WhenMappings"
    private const val NULL_LABEL = "null"
}

/**
 * The enum map arrays a class declares, read from its static initialiser: javac's `$SwitchMap$` arrays
 * and kotlinc's `$EnumSwitchMapping$` arrays. [lookup] returns a class's bytes, and this never loads
 * the class. A class the lookup cannot read, or throws on, has no maps.
 */
class EnumSwitchMappings(
    private val lookup: (internalName: String) -> ByteArray?,
) {
    /** One map array: the enum it maps and the constant each map value stands for. */
    class Mapping(
        val enumInternalName: String,
        val constantsByValue: Map<Int, String>,
    )

    private val byOwner = HashMap<String, Map<String, Mapping>>()

    /** The map arrays [ownerInternalName] declares, by field name. */
    fun of(ownerInternalName: String): Map<String, Mapping> =
        byOwner.getOrPut(ownerInternalName) {
            try {
                lookup(ownerInternalName)?.let(::read) ?: emptyMap()
            } catch (_: Exception) {
                emptyMap()
            }
        }

    private fun read(bytes: ByteArray): Map<String, Mapping> {
        val entries = HashMap<String, MutableList<Triple<String, String, Int>>>()
        ClassReader(bytes).accept(
            object : ClassVisitor(Opcodes.ASM9) {
                override fun visitMethod(
                    access: Int,
                    name: String,
                    descriptor: String,
                    signature: String?,
                    exceptions: Array<out String>?,
                ): MethodVisitor? = if (name == "<clinit>") InitializerVisitor(entries) else null
            },
            ClassReader.SKIP_DEBUG or ClassReader.SKIP_FRAMES,
        )
        return entries
            .mapNotNull { (field, stores) ->
                val enumClass = stores.first().first
                if (stores.any { it.first != enumClass }) return@mapNotNull null
                val byValue = stores.associate { it.third to it.second }
                if (byValue.size != stores.size) return@mapNotNull null
                field to Mapping(enumClass, byValue)
            }.toMap()
    }

    private class InitializerVisitor(
        private val entries: MutableMap<String, MutableList<Triple<String, String, Int>>>,
    ) : MethodVisitor(Opcodes.ASM9) {
        private sealed interface Target {
            data class Field(
                val name: String,
            ) : Target

            data class Local(
                val index: Int,
            ) : Target
        }

        private val pendingByLocal = HashMap<Int, MutableList<Triple<String, String, Int>>>()
        private var array: Target? = null
        private var constant: Pair<String, String>? = null
        private var ordinalRead = false
        private var value: Int? = null
        private var loadedLocal: Int? = null

        private fun reset() {
            array = null
            constant = null
            ordinalRead = false
            value = null
        }

        private fun other() {
            reset()
            loadedLocal = null
        }

        override fun visitFieldInsn(
            opcode: Int,
            owner: String,
            name: String,
            descriptor: String,
        ) {
            val local = loadedLocal
            when {
                opcode == Opcodes.GETSTATIC && descriptor == "[I" -> {
                    other()
                    array = Target.Field(name)
                }

                opcode == Opcodes.GETSTATIC && array != null && constant == null && descriptor == "L$owner;" -> {
                    constant = owner to name
                }

                opcode == Opcodes.PUTSTATIC && descriptor == "[I" && local != null && array == Target.Local(local) -> {
                    pendingByLocal.remove(local)?.let { entries.getOrPut(name) { mutableListOf() } += it }
                    other()
                }

                else -> {
                    other()
                }
            }
        }

        override fun visitVarInsn(
            opcode: Int,
            varIndex: Int,
        ) {
            other()
            when (opcode) {
                Opcodes.ALOAD -> {
                    array = Target.Local(varIndex)
                    loadedLocal = varIndex
                }

                Opcodes.ASTORE -> {
                    pendingByLocal[varIndex] = mutableListOf()
                }
            }
        }

        override fun visitMethodInsn(
            opcode: Int,
            owner: String,
            name: String,
            descriptor: String,
            isInterface: Boolean,
        ) {
            val current = constant
            if (opcode == Opcodes.INVOKEVIRTUAL && name == "ordinal" && descriptor == "()I" && current?.first == owner && !ordinalRead) {
                ordinalRead = true
            } else {
                other()
            }
        }

        override fun visitInsn(opcode: Int) {
            when {
                opcode == Opcodes.NOP -> {}

                ordinalRead && value == null && opcode in Opcodes.ICONST_M1..Opcodes.ICONST_5 -> {
                    value = opcode - Opcodes.ICONST_0
                }

                opcode == Opcodes.IASTORE && ordinalRead && value != null -> {
                    store()
                    other()
                }

                else -> {
                    other()
                }
            }
        }

        override fun visitIntInsn(
            opcode: Int,
            operand: Int,
        ) {
            if (ordinalRead && value == null && (opcode == Opcodes.BIPUSH || opcode == Opcodes.SIPUSH)) value = operand else other()
        }

        override fun visitLdcInsn(value: Any?) {
            if (ordinalRead && this.value == null && value is Int) this.value = value else other()
        }

        private fun store() {
            val (enumClass, constantName) = constant ?: return
            val entry = Triple(enumClass, constantName, value ?: return)
            when (val target = array) {
                is Target.Field -> {
                    entries.getOrPut(target.name) { mutableListOf() } += entry
                }

                is Target.Local -> {
                    pendingByLocal[target.index]?.add(entry)
                }

                null -> {}
            }
        }

        override fun visitTypeInsn(
            opcode: Int,
            type: String,
        ) = other()

        override fun visitIincInsn(
            varIndex: Int,
            increment: Int,
        ) = other()

        override fun visitInvokeDynamicInsn(
            name: String,
            descriptor: String,
            bootstrapMethodHandle: Handle,
            vararg bootstrapMethodArguments: Any,
        ) = other()

        override fun visitJumpInsn(
            opcode: Int,
            label: Label,
        ) = other()

        override fun visitTableSwitchInsn(
            min: Int,
            max: Int,
            dflt: Label,
            vararg labels: Label,
        ) = other()

        override fun visitLookupSwitchInsn(
            dflt: Label,
            keys: IntArray,
            labels: Array<out Label>,
        ) = other()
    }
}
