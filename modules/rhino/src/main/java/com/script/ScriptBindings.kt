package com.script

import com.script.rhino.RhinoJsonPreinit
import org.mozilla.javascript.Context
import org.mozilla.javascript.NativeObject
import org.mozilla.javascript.ScriptableObject

class ScriptBindings : NativeObject() {

    companion object {
        /** T1-05：延迟初始化加锁，避免共享 scope 并发首次构建竞态。 */
        private val lock = Any()

        private val topLevelScope: ScriptableObject by lazy {
            synchronized(lock) {
                val cx = Context.enter()
                try {
                    // T1-05：initStandardObjects 后立刻求值 JSON，避免首个脚本线程并发触发惰性注册
                    cx.initStandardObjects().also { RhinoJsonPreinit.ensureJson(it) }
                } finally {
                    Context.exit()
                }
            }
        }
    }

    init {
        prototype = topLevelScope
    }

    operator fun set(key: String, value: Any?) {
        Context.enter()
        try {
            put(key, this, Context.javaToJS(value, this))
        } finally {
            Context.exit()
        }
    }

    operator fun set(index: Int, value: Any?) {
        Context.enter()
        try {
            put(index, this, Context.javaToJS(value, this))
        } finally {
            Context.exit()
        }
    }

    fun put(key: String, value: Any?) {
        set(key, value)
    }

}
