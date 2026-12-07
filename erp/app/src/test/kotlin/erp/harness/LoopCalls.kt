package erp.harness

import org.springframework.asm.ClassReader
import org.springframework.asm.ClassVisitor
import org.springframework.asm.Label
import org.springframework.asm.MethodVisitor
import org.springframework.asm.SpringAsmInfo

/**
 * As chamadas que um método faz dentro de um laço, lidas do bytecode. `for`, `while`, `forEach` e `map` (inline) viram,
 * no próprio método, um salto para trás: o que fica entre o alvo do salto e o salto roda uma vez por volta. Uma chamada a
 * outro método da mesma classe dentro do laço conta com tudo o que esse método chama, em qualquer profundidade.
 */
object LoopCalls {
    /**
     * [owner] e [name] da chamada, em notação do bytecode (`erp/stock/application/MaterialAccounts`). Os nomes saem sem o
     * sufixo que o compilador põe nos métodos com parâmetro de classe de valor (`find-gcaLEww`) e sem `$default`.
     */
    data class Call(val method: String, val owner: String, val name: String)

    /** [wanted] recebe dono, nome e descritor JVM de cada chamada. */
    fun of(type: Class<*>, wanted: (owner: String, name: String, descriptor: String) -> Boolean): List<Call> {
        val path = "/" + type.name.replace('.', '/') + ".class"
        val bytes = checkNotNull(type.getResourceAsStream(path)) { "Sem bytecode: $path" }.use { it.readBytes() }
        val methods = mutableMapOf<String, Scan>()
        val self = type.name.replace('.', '/')
        ClassReader(bytes).accept(
            object : ClassVisitor(SpringAsmInfo.ASM_VERSION) {
                override fun visitMethod(access: Int, name: String, descriptor: String, signature: String?, exceptions: Array<String>?) =
                    Scan(name).also { methods[name + descriptor] = it }
            },
            ClassReader.SKIP_DEBUG,
        )
        fun reaches(call: Invocation, seen: MutableSet<String> = mutableSetOf()): List<Invocation> {
            if (call.owner != self) return listOf(call).filter { wanted(it.owner, it.name, it.descriptor) }
            val key = call.name + call.descriptor
            val scan = methods[key]?.takeIf { seen.add(key) } ?: return emptyList()
            return scan.calls.flatMap { reaches(it, seen) }
        }
        return methods.values.flatMap { scan ->
            scan.looped().flatMap { reaches(it) }.map { Call(plain(scan.method), it.owner, plain(it.name)) }
        }.distinct()
    }

    private fun plain(name: String) = name.substringBefore('-').removeSuffix("\$default")

    private data class Invocation(val at: Int, val owner: String, val name: String, val descriptor: String)

    private class Scan(val method: String) : MethodVisitor(SpringAsmInfo.ASM_VERSION) {
        private var at = 0
        private val labels = mutableMapOf<Label, Int>()
        private val jumps = mutableListOf<Pair<Int, Label>>()
        val calls = mutableListOf<Invocation>()

        override fun visitLabel(label: Label) {
            labels[label] = at
        }

        override fun visitMethodInsn(opcode: Int, owner: String, name: String, descriptor: String, isInterface: Boolean) {
            calls += Invocation(at++, owner, name, descriptor)
        }

        override fun visitJumpInsn(opcode: Int, label: Label) {
            jumps += at++ to label
        }

        /** As chamadas entre o alvo e a origem de cada salto para trás. */
        fun looped(): List<Invocation> = jumps.mapNotNull { (jump, label) -> labels[label]?.takeIf { it <= jump }?.let { it until jump } }
            .flatMap { loop -> calls.filter { it.at in loop } }.distinct()
    }
}
