package io.github.thiesi.chitchat.feature.admin

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.thiesi.chitchat.core.admin.AdminOperations
import io.github.thiesi.chitchat.core.admin.DirectoryPerson
import io.github.thiesi.chitchat.core.admin.PeopleFilter
import io.github.thiesi.chitchat.core.admin.PeopleQuery
import io.github.thiesi.chitchat.core.admin.PeopleSort
import io.github.thiesi.chitchat.core.admin.isUsernamePart
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.profile.ProfileOperations
import io.github.thiesi.chitchat.core.profile.ProfileRequest
import io.github.thiesi.chitchat.core.profile.ProfileSnapshot
import io.github.thiesi.chitchat.core.session.RateBudget
import io.github.thiesi.chitchat.core.session.RateLimitNotice
import io.github.thiesi.chitchat.core.session.isRateBudgetRefusal
import io.github.thiesi.chitchat.feature.account.awaitReady
import io.github.thiesi.chitchat.feature.account.identity
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** One person's page. [person] is what the directory says, [profile] what may be done to them. */
data class PersonUi(val id: Long = 0, val person: DirectoryPerson? = null, val profile: ProfileSnapshot? = null,
    val loading: Boolean = false, val error: ApiFailure? = null,
    /** The account is gone. */
    val gone: Boolean = false) { override fun toString() = "PersonUi" }

data class PeopleUi(
    /** What's in the field. Only [query] has been asked for. */
    val typed: String = "", val query: PeopleQuery = PeopleQuery(), val invalid: Boolean = false,
    val people: List<DirectoryPerson>? = null, val counts: Map<PeopleFilter, Int>? = null, val next: String? = null,
    val loading: Boolean = false, val loadingMore: Boolean = false, val error: ApiFailure? = null,
    val limit: RateLimitNotice? = null, val refusals: Int = 0, val refused: Boolean = false,
    val open: PersonUi? = null,
) { override fun toString() = "PeopleUi" }

/**
 * Everyone with an account, and one of them. Every read is explicit: opening or returning, Search, a filter, the order, More.
 * Nothing polls and nothing is stored. What can be done to someone is the moderation sheet's business.
 */
class PeopleViewModel(private val operations: AdminOperations, private val profiles: ProfileOperations) : ViewModel() {
    val session = operations.session
    private val mutable = MutableStateFlow(PeopleUi())
    val state = mutable.asStateFlow()
    private var identity = session.value.identity()
    private var reading: Job? = null
    private var person: Job? = null

    init {
        viewModelScope.launch {
            session.collect { if (it.identity() != identity) { identity = it.identity(); stop(); mutable.value = PeopleUi() } }
        }
    }

    fun type(text: String) { mutable.value = mutable.value.copy(typed = text, invalid = false) }
    fun search() {
        val text = mutable.value.typed.trim()
        if (!isUsernamePart(text)) { mutable.value = mutable.value.copy(invalid = true); return }
        ask(mutable.value.query.copy(search = text))
    }
    fun show(filter: PeopleFilter) { if (filter != mutable.value.query.filter) ask(mutable.value.query.copy(filter = filter)) }
    fun order(sort: PeopleSort) { if (sort != mutable.value.query.sort) ask(mutable.value.query.copy(sort = sort)) }
    /** Opening, returning, Refresh and Try again: the first page, as it's asked for now. */
    fun load() = read(mutable.value.query, keep = true)
    private fun ask(query: PeopleQuery) = read(query, keep = false)

    private fun read(query: PeopleQuery, keep: Boolean) {
        if (identity == null) return
        reading?.cancel()
        mutable.value = mutable.value.let { it.copy(query = query, invalid = false, loading = true, loadingMore = false, error = null, refused = false,
            people = it.people?.takeIf { _ -> keep }, next = it.next?.takeIf { _ -> keep }, counts = it.counts?.takeIf { _ -> it.query.search == query.search }) }
        reading = viewModelScope.launch {
            try {
                val page = operations.people(session.awaitReady(identity), query)
                mutable.value = mutable.value.copy(loading = false, people = page.people, counts = page.counts, next = page.next, limit = null)
            } catch (failure: ApiFailure) { failed(failure) }
        }
    }

    fun more() {
        val value = mutable.value
        val next = value.next ?: return
        if (identity == null || value.loading || value.loadingMore) return
        mutable.value = value.copy(loadingMore = true, error = null)
        reading = viewModelScope.launch {
            try {
                val page = operations.people(session.awaitReady(identity), value.query, next)
                mutable.value = mutable.value.let { now ->
                    // Someone who signed in meanwhile can come up twice in that order.
                    val known = now.people.orEmpty().mapTo(HashSet()) { it.id }
                    now.copy(loadingMore = false, people = now.people.orEmpty() + page.people.filter { it.id !in known }, counts = page.counts,
                        next = page.next, limit = null) }
            } catch (failure: ApiFailure) { failed(failure) }
        }
    }

    private fun failed(failure: ApiFailure) {
        mutable.value = mutable.value.let { val idle = it.copy(loading = false, loadingMore = false)
            when {
                failure.isRateBudgetRefusal() -> idle.copy(refusals = it.refusals + 1, limit = RateLimitNotice(RateBudget.ADMIN_USER_SEARCH, failure.retryAfterSeconds != null))
                failure.status == 403 -> PeopleUi(refused = true)
                else -> idle.copy(error = failure)
            } }
    }

    /** Someone's page came up, came back, or the moderation sheet closed over it: their profile, then their directory entry. */
    fun open(id: Long) {
        if (id <= 0 || identity == null) return
        person?.cancel()
        val known = mutable.value.open?.takeIf { it.id == id } ?: PersonUi(id, mutable.value.people?.firstOrNull { it.id == id })
        mutable.value = mutable.value.copy(open = known.copy(loading = true, error = null))
        person = viewModelScope.launch {
            fun settle(change: (PersonUi) -> PersonUi) { mutable.value = mutable.value.let { it.copy(open = it.open?.takeIf { now -> now.id == id }?.let(change)) } }
            try {
                // Someone whose account is closing has an entry but no profile.
                val profile = try { profiles.load(session.awaitReady(identity), ProfileRequest(id, null)) }
                    catch (failure: ApiFailure) { if (failure.status == 404) null else throw failure }
                val name = profile?.profile?.username ?: known.person?.username
                // Without a name there's nothing to look up and nothing to show: as before, that reads as gone.
                val entry = name?.takeIf(::isUsernamePart)?.let { find(id, it) } ?: Entry.ABSENT
                // Only an entry the directory definitely doesn't have says that the account is gone.
                settle { PersonUi(id, entry.person ?: it.person?.takeIf { _ -> profile != null }, profile,
                    gone = profile == null && entry === Entry.ABSENT) }
            } catch (failure: ApiFailure) { settle { it.copy(loading = false, error = failure) } }
        }
    }
    /** [person] when the directory has it; [ABSENT] only when it definitely hasn't; [UNKNOWN] when nobody can say. */
    private class Entry(val person: DirectoryPerson?) {
        companion object { val ABSENT = Entry(null); val UNKNOWN = Entry(null) }
    }

    /**
     * [id]'s directory entry, searched by their full username. The list is in ascending ID, so other accounts whose names
     * start the same way may come first: follow the pages until it's there, or one passes [id], or they end. At most
     * [LOOKUP_PAGES] pages; past that it's [Entry.UNKNOWN], never gone.
     */
    private suspend fun find(id: Long, name: String): Entry {
        var cursor: String? = null
        repeat(LOOKUP_PAGES) {
            val page = operations.people(session.awaitReady(identity), PeopleQuery(name), cursor)
            page.people.firstOrNull { it.id == id }?.let { return Entry(it) }
            if (page.next == null || page.people.any { it.id > id }) return Entry.ABSENT
            cursor = page.next
        }
        return Entry.UNKNOWN
    }

    fun close() { person?.cancel(); mutable.value = mutable.value.copy(open = null) }

    /** Another part of the app is in front now; the next visit starts with everyone. */
    fun leave() { stop(); mutable.value = PeopleUi() }
    private fun stop() { reading?.cancel(); person?.cancel() }

    companion object {
        /** 250 accounts whose names start with this person's whole name and are older than theirs. */
        internal const val LOOKUP_PAGES = 5
        fun factory(operations: AdminOperations, profiles: ProfileOperations): ViewModelProvider.Factory =
            viewModelFactory { initializer { PeopleViewModel(operations, profiles) } }
    }
}
