package com.hawkslol.zpbw

import com.hawkslol.zpbw.nativebridge.NativeIdentity

internal enum class StableProductContract(val responseCount: Int, val acceptConstructor: String) {
    MC26_2(2, "(I)V"),
    MC26_3(1, "(IDDDFF)V")
}

internal enum class NativeTestTarget(val gameId: String, private val product: StableProductContract?) {
    MC26_2("26.2", StableProductContract.MC26_2),
    MC26_3("26.3", StableProductContract.MC26_3),
    PRE2("26.4-pre-2", null),
    RC1("26.4-rc-1", StableProductContract.MC26_3),
    MC26_4("26.4", StableProductContract.MC26_3);

    fun requireProductContract(): StableProductContract =
        checkNotNull(product) { "Full-product assertions are untested for $gameId" }

    companion object {
        fun fromGameId(id: String): NativeTestTarget =
            entries.singleOrNull { it.gameId == id } ?: error("Unknown native test target: $id")

        fun configured(): NativeTestTarget {
            val target = fromGameId(checkNotNull(System.getProperty("zpbw.nativeTarget")) { "Missing native test target" })
            check(target.gameId == NativeIdentity.TARGET) { "Configured game does not match compiled native identity" }
            return target
        }
    }
}
