package app.tubehaus.engine

import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.binding.asyncFunction
import com.dokar.quickjs.binding.function
import kotlinx.coroutines.CoroutineDispatcher







interface JsRuntime {
    fun function(name: String, f: (Array<Any?>) -> Any?)
    fun asyncFunction(name: String, f: suspend (Array<Any?>) -> Any?)
    suspend fun evaluate(code: String, name: String): Any?
    suspend fun await(code: String, name: String)
    fun close()
}

@OptIn(ExperimentalUnsignedTypes::class)
class QuickJsRuntime(thread: CoroutineDispatcher, memory: Long, stack: Long) : JsRuntime {
    private val q = QuickJs.create(thread).apply { memoryLimit = memory; maxStackSize = stack }
    private fun inn(a: Array<Any?>) = Array(a.size) { i -> a[i].let { if (it is UByteArray) it.asByteArray() else it } }
    private fun out(v: Any?) = if (v is ByteArray) v.asUByteArray() else v
    override fun function(name: String, f: (Array<Any?>) -> Any?) { q.function(name) { a -> out(f(inn(a))) } }
    override fun asyncFunction(name: String, f: suspend (Array<Any?>) -> Any?) { q.asyncFunction(name) { a -> out(f(inn(a))) } }
    override suspend fun evaluate(code: String, name: String): Any? = q.evaluate<Any?>(code, name, false)
    override suspend fun await(code: String, name: String) { q.evaluate<Any?>("await ($code)", name, false) }
    override fun close() { runCatching { q.close() } }
}
