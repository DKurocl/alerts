package ua.olex.alerts

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.runBlocking
import org.junit.Test

class RaceProbe {
    @Test fun lost() = runBlocking {
        var lost = 0
        repeat(100_000) {
            var value: String? = null
            flow { emit("previous"); throw java.io.IOException() }.flowOn(Dispatchers.Default).catch { }.collect { value = it }
            if (value == null) lost++
        }
        println("COST race: $lost of 100000 values lost before the failure")
    }
}
