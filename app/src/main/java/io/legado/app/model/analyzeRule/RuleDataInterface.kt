package io.legado.app.model.analyzeRule

interface RuleDataInterface {

    // T1-27：改为可变映射语义，实现统一用 ConcurrentHashMap（脚本/搜索线程并发写不再丢写）
    val variableMap: MutableMap<String, String>

    fun putVariable(key: String, value: String?): Boolean {
        // contains → 写入 之间存在窗口，必须在同一临界区内完成（CHM 只保证单操作原子）
        synchronized(variableMap) {
            val keyExist = variableMap.contains(key)
            return when {
                value == null -> {
                    variableMap.remove(key)
                    putBigVariable(key, null)
                    keyExist
                }

                value.length < 10000 -> {
                    putBigVariable(key, null)
                    variableMap[key] = value
                    true
                }

                else -> {
                    variableMap.remove(key)
                    putBigVariable(key, value)
                    keyExist
                }
            }
        }
    }

    fun putBigVariable(key: String, value: String?)

    fun getVariable(key: String): String {
        return variableMap[key] ?: getBigVariable(key) ?: ""
    }

    fun getBigVariable(key: String): String?

}