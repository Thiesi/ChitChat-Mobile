package io.github.thiesi.chitchat.feature.account

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.thiesi.chitchat.core.account.UsernameChoice
import io.github.thiesi.chitchat.core.account.UsernameOperations
import io.github.thiesi.chitchat.core.account.isValidUsername
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.session.RateBudget
import io.github.thiesi.chitchat.core.session.RateLimitNotice
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.session.isRateBudgetRefusal
import io.github.thiesi.chitchat.feature.policies.rulesUpdateScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** One requirement as it stands: a new one, or a newly refused write, opens the chooser again. */
data class UsernameScope(val account: Long, val generation: Long, val requiredAt: String, val refusal: Long)

/** The required choice for [session], or null. Rules come first: while they need accepting, only they show. */
fun usernameScope(session: SessionState): UsernameScope? {
    val user = session.user ?: return null
    val required = session.requiredUsername ?: return null
    if (session.phase != SessionPhase.AUTHENTICATED || session.updateRequired || rulesUpdateScope(session) != null) return null
    return UsernameScope(user.id, session.generation, required.requiredAt, session.usernameRefusal)
}

sealed interface UsernameProblem {
    data object Invalid : UsernameProblem
    data object Taken : UsernameProblem
    /** The answer was lost; only Check follows. */
    data object Unknown : UsernameProblem
    /** Check found the choice still open. */
    data object NotChanged : UsernameProblem
    class Limited(val notice: RateLimitNotice) : UsernameProblem
    class Failed(val failure: ApiFailure) : UsernameProblem
}

/** Said once above the screens afterwards. */
sealed interface UsernameNotice {
    data class Saved(val name: String) : UsernameNotice
    data object NotNeeded : UsernameNotice
    /** The notification was opened after a name was chosen. */
    data object AlreadyChosen : UsernameNotice
}

data class UsernameUi(val dismissed: UsernameScope? = null, val saving: Boolean = false, val problem: UsernameProblem? = null,
    val notice: UsernameNotice? = null)

/**
 * Choose a new username (play-readiness.md "Required username change"). It opens once per requirement and again after a
 * write the server refused for it. One POST per Save, never resent, and nothing refused earlier is sent again either.
 */
class UsernameViewModel(private val operations: UsernameOperations) : ViewModel() {
    private val mutable = MutableStateFlow(UsernameUi())
    val state = mutable.asStateFlow()
    private var identity = operations.state.value.identity()
    private var settledRefusal = operations.state.value.usernameRefusal

    init {
        viewModelScope.launch {
            operations.state.collect { session ->
                val next = session.identity()
                if (next != identity) { identity = next; settledRefusal = session.usernameRefusal; mutable.value = UsernameUi() }
                // A refused write before this session knew why: one read, which then opens the chooser.
                else if (session.usernameRefusal > settledRefusal && !session.busy) {
                    settledRefusal = session.usernameRefusal
                    if (session.requiredUsername == null) launch { operations.refresh() }
                }
            }
        }
    }

    /** The banner, the You row or the notification. */
    fun open() {
        mutable.value = if (operations.state.value.requiredUsername == null) mutable.value.copy(notice = UsernameNotice.AlreadyChosen)
            else mutable.value.copy(dismissed = null)
    }

    fun notNow(session: SessionState) {
        if (!mutable.value.saving) mutable.value = mutable.value.copy(dismissed = usernameScope(session), problem = null)
    }

    fun edited() {
        if (!mutable.value.saving && mutable.value.problem != UsernameProblem.Unknown) mutable.value = mutable.value.copy(problem = null)
    }

    fun dismissNotice() { mutable.value = mutable.value.copy(notice = null) }

    fun save(name: String, session: SessionState) {
        if (mutable.value.saving || mutable.value.problem == UsernameProblem.Unknown || usernameScope(session) == null) return
        if (!isValidUsername(name)) { mutable.value = mutable.value.copy(problem = UsernameProblem.Invalid); return }
        settle { when (val choice = operations.chooseUsername(name, session)) {
            is UsernameChoice.Saved -> UsernameUi(notice = UsernameNotice.Saved(choice.name))
            UsernameChoice.Invalid -> UsernameUi(problem = UsernameProblem.Invalid)
            UsernameChoice.Taken -> UsernameUi(problem = UsernameProblem.Taken)
            UsernameChoice.Unknown -> UsernameUi(problem = UsernameProblem.Unknown)
            UsernameChoice.NotRequired -> { operations.refresh(); UsernameUi(notice = UsernameNotice.NotNeeded) }
            is UsernameChoice.Failed -> UsernameUi(problem = if (choice.failure.isRateBudgetRefusal())
                UsernameProblem.Limited(RateLimitNotice(RateBudget.USERNAME_CHANGE, choice.failure.retryAfterSeconds != null))
                else UsernameProblem.Failed(choice.failure))
        } }
    }

    /** After a lost answer: one session read says which it was. */
    fun check() {
        if (mutable.value.saving || mutable.value.problem != UsernameProblem.Unknown) return
        settle {
            val before = operations.state.value.bootstrapSequence
            operations.refresh()
            val session = operations.state.value
            when {
                session.bootstrapSequence == before -> UsernameUi(problem = UsernameProblem.Unknown)
                session.requiredUsername == null -> UsernameUi(notice = session.user?.let { UsernameNotice.Saved(it.username) })
                else -> UsernameUi(problem = UsernameProblem.NotChanged)
            }
        }
    }

    /** Runs [work] as the one action in progress; its result counts only for the same sign-in. */
    private fun settle(work: suspend () -> UsernameUi) {
        val mine = identity ?: return
        mutable.value = mutable.value.copy(saving = true, problem = mutable.value.problem.takeIf { it == UsernameProblem.Unknown }, notice = null)
        viewModelScope.launch {
            var result: UsernameUi? = null
            try { result = work() } finally {
                if (identity == mine) mutable.value = (result ?: UsernameUi()).copy(dismissed = mutable.value.dismissed)
            }
        }
    }

    companion object {
        fun factory(operations: UsernameOperations): ViewModelProvider.Factory = viewModelFactory {
            initializer { UsernameViewModel(operations) }
        }
    }
}
