package cloud.nalet.chino.mobile.data

import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * A state that is worked out rather than kept: [value] is read as it is asked
 * for ([read]), so it is never behind what it is worked out from - no
 * coroutine has to run first, as with stateIn. [changes] says the same to
 * those who collect it.
 */
@OptIn(ExperimentalForInheritanceCoroutinesApi::class)
internal class ValueNow<T>(private val read: () -> T, private val changes: Flow<T>) : StateFlow<T> {
    override val value: T get() = read()
    override val replayCache: List<T> get() = listOf(value)

    override suspend fun collect(collector: FlowCollector<T>): Nothing {
        changes.distinctUntilChanged().collect(collector)
        awaitCancellation()
    }
}

/** What [this] holds for the account signed in now ([account]), from the
 *  moment another one is: [of] says what that is. */
internal fun <S, T> StateFlow<S>.forTheAccountNow(account: StateFlow<String?>, of: (S, String?) -> T): StateFlow<T> =
    ValueNow({ of(value, account.value) }, combine(this, account) { kept, id -> of(kept, id) })
