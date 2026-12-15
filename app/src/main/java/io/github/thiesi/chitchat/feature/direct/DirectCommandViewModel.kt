package io.github.thiesi.chitchat.feature.direct

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.thiesi.chitchat.core.conversation.MessagePerson
import io.github.thiesi.chitchat.core.direct.DirectOperations
import io.github.thiesi.chitchat.core.direct.validateDirectSearch
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.session.SessionState
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class DirectCommandStep { LOOKING, FOUND,
    /** Nobody the server lets this person write to has exactly that name. */
    NOBODY,
    /** Something unsent is already waiting in that conversation, and it is never replaced. */
    UNSENT, FAILED }

/** One `/dm` from one room (room-commands.md). It belongs to exactly the [draft] it was typed in. */
class DirectCommand internal constructor(val roomId: Long, val draft: String, val name: String, val message: String,
    val step: DirectCommandStep, val person: MessagePerson? = null, val failure: ApiFailure? = null) {
    internal fun next(step: DirectCommandStep, person: MessagePerson? = this.person, failure: ApiFailure? = null) =
        DirectCommand(roomId, draft, name, message, step, person, failure)
    override fun toString() = "DirectCommand"
}

/**
 * Finds the person a `/dm` names: one GET, no message. The room's screen then opens their conversation with the text ready
 * to send there, so a direct message is only ever sent from its own conversation, with that conversation's rules.
 */
class DirectCommandViewModel(private val operations: DirectOperations) : ViewModel() {
    private val session = operations.session
    private val mutable = MutableStateFlow<DirectCommand?>(null)
    val state = mutable.asStateFlow()
    private var identity = session.value.directIdentity()
    private var job: Job? = null

    init {
        viewModelScope.launch {
            session.collect { if (it.directIdentity() != identity) { identity = it.directIdentity(); clear() } }
        }
    }

    fun run(expected: SessionState, roomId: Long, draft: String, name: String, message: String) {
        val owner = expected.directIdentity() ?: return
        if (owner != session.value.directIdentity() || mutable.value?.step == DirectCommandStep.LOOKING) return
        identity = owner
        val command = DirectCommand(roomId, draft, name, message, DirectCommandStep.LOOKING)
        if (!validateDirectSearch(name)) { mutable.value = command.next(DirectCommandStep.NOBODY); return }
        mutable.value = command
        job = viewModelScope.launch {
            val answer = try {
                val person = operations.search(name, 10).firstOrNull { it.username.equals(name, ignoreCase = true) }
                command.next(if (person == null) DirectCommandStep.NOBODY else DirectCommandStep.FOUND, person)
            } catch (failure: ApiFailure) { command.next(DirectCommandStep.FAILED, failure = failure) }
            if (mutable.value === command && owner == session.value.directIdentity()) mutable.value = answer
        }
    }

    /** The conversation already holds something unsent. */
    fun unsent(found: DirectCommand) { if (mutable.value === found) mutable.value = found.next(DirectCommandStep.UNSENT) }

    /** The person went on typing: what was looked up belonged to the earlier text, even if they type it again. */
    fun edited(roomId: Long, draft: String) { if (mutable.value?.let { it.roomId == roomId && it.draft != draft } == true) clear() }

    /** Opened, edited, or the room was left: nothing opens later on its own. */
    fun clear() { job?.cancel(); job = null; mutable.value = null }

    companion object {
        fun factory(operations: DirectOperations): ViewModelProvider.Factory = viewModelFactory {
            initializer { DirectCommandViewModel(operations) }
        }
    }
}
