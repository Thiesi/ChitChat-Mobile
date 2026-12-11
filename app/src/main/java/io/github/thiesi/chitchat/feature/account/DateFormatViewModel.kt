package io.github.thiesi.chitchat.feature.account

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.thiesi.chitchat.core.account.DisplayPreferenceOperations
import io.github.thiesi.chitchat.core.conversation.DisplayPreferences
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.session.isLocalRefusal
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class DateFormatState(val saving: Boolean = false, val failure: ApiFailure? = null,
    /** The answer was lost. Choosing again is safe: it sets a value, it doesn't add anything. */
    val unconfirmed: Boolean = false)

/**
 * The account's date format and clock (date-format.md). Each choice is one request, never sent again by itself, and the
 * session shows only what the server confirmed. Leaving the screen lets it finish; another account drops it.
 */
class DateFormatViewModel(private val operations: DisplayPreferenceOperations) : ViewModel() {
    private val mutable = MutableStateFlow(DateFormatState())
    internal val session get() = operations.session
    val state = mutable.asStateFlow()
    private var identity = operations.session.value.identity()
    private var job: Job? = null

    init {
        viewModelScope.launch {
            operations.session.collect { session ->
                val next = session.identity()
                if (next != identity) { identity = next; job?.cancel(); job = null; mutable.value = DateFormatState() }
            }
        }
    }

    /** Null is Automatic. */
    fun chooseFormat(locale: String?) = change { it.copy(dateLocale = locale) }
    fun chooseClock(cycle: String?) = change { it.copy(hourCycle = cycle) }

    /** The screen opened: an old line doesn't greet the next visit. */
    fun opened() { if (!mutable.value.saving) mutable.value = DateFormatState() }

    private fun change(choose: (DisplayPreferences) -> DisplayPreferences) {
        val expected: SessionState = operations.session.value
        val owner = expected.identity() ?: return
        val current = expected.chatPolicy?.display ?: return
        val value = choose(current)
        if (mutable.value.saving || expected.user?.guest != false) return
        // After a lost answer the shown value may be old, so choosing it again is a real choice.
        if (value == current && !mutable.value.unconfirmed) { mutable.value = DateFormatState(); return }
        mutable.value = DateFormatState(saving = true)
        job = viewModelScope.launch {
            val outcome = try {
                operations.change(expected, value); DateFormatState()
            } catch (failure: ApiFailure) {
                if (!failure.isLocalRefusal() && failure.answerLost()) DateFormatState(unconfirmed = true) else DateFormatState(failure = failure)
            }
            if (operations.session.value.identity() == owner) mutable.value = outcome
        }
    }

    companion object {
        fun factory(operations: DisplayPreferenceOperations): ViewModelProvider.Factory = viewModelFactory {
            initializer { DateFormatViewModel(operations) }
        }
    }
}
