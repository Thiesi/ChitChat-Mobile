package io.github.thiesi.chitchat.feature.moderation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.thiesi.chitchat.core.moderation.CaseFilter
import io.github.thiesi.chitchat.core.moderation.CasePerson
import io.github.thiesi.chitchat.core.moderation.CaseStatus
import io.github.thiesi.chitchat.core.moderation.ReportCase
import io.github.thiesi.chitchat.core.moderation.ReportCaseOperations
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.session.RateBudget
import io.github.thiesi.chitchat.core.session.RateLimitNotice
import io.github.thiesi.chitchat.core.session.isRateBudgetRefusal
import io.github.thiesi.chitchat.feature.account.awaitReady
import io.github.thiesi.chitchat.feature.account.identity
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** How many reports are open, as the You tab says it. [more]: at least that many. */
data class OpenReports(val count: Int, val more: Boolean)

data class ReportQueueUi(
    val status: CaseStatus? = CaseStatus.OPEN, val people: Boolean? = null,
    /** Set when the list came from someone's "Earlier reports". */
    val person: CasePerson? = null,
    val cases: List<ReportCase>? = null, val nextBefore: Long? = null,
    val loading: Boolean = false, val loadingMore: Boolean = false, val error: ApiFailure? = null,
    val limit: RateLimitNotice? = null, val refusals: Int = 0,
    /** The server doesn't let this account look after any reports, or not any more. */
    val refused: Boolean = false,
    /** For the You tab: null until the server has said that this account may look after reports. */
    val open: OpenReports? = null,
) {
    val filter get() = CaseFilter(status, people, person?.id)
    override fun toString() = "ReportQueueUi"
}

/**
 * The list of reports, newest first. Every read is explicit: opening or returning, a filter, More, Refresh. Nothing polls.
 * Memory only.
 */
class ReportQueueViewModel(private val operations: ReportCaseOperations) : ViewModel() {
    val session = operations.session
    private val mutable = MutableStateFlow(ReportQueueUi())
    val state = mutable.asStateFlow()
    private var identity = session.value.identity()
    private var reading: Job? = null
    private var counting: Job? = null

    init {
        viewModelScope.launch {
            session.collect {
                if (it.identity() != identity) { identity = it.identity(); reading?.cancel(); counting?.cancel(); mutable.value = ReportQueueUi() }
            }
        }
    }

    /** The You tab came up, and this account may have reports to look after. Any failure only hides the number. */
    fun count() {
        if (identity == null || counting?.isActive == true) return
        counting = viewModelScope.launch {
            val found = try {
                val page = operations.cases(session.awaitReady(identity), CaseFilter())
                OpenReports(page.cases.size, page.nextBefore != null)
            } catch (failure: ApiFailure) {
                // Only the server's own no takes the row away; a lost connection keeps what it said last.
                if (failure.status == 403) null else mutable.value.open
            }
            mutable.value = mutable.value.copy(open = found)
        }
    }

    /** Opening, returning, Refresh and Try again: the first page for the current filters. */
    fun load() = read(keep = true)
    fun showStatus(status: CaseStatus?) { if (status != mutable.value.status) { mutable.value = mutable.value.copy(status = status); read(keep = false) } }
    fun showKind(people: Boolean?) { if (people != mutable.value.people) { mutable.value = mutable.value.copy(people = people); read(keep = false) } }
    /** Everything that was reported about [person], or everyone again. */
    fun about(person: CasePerson?) {
        mutable.value = mutable.value.copy(person = person, people = null, status = if (person == null) CaseStatus.OPEN else null)
        read(keep = false)
    }

    private fun read(keep: Boolean) {
        if (identity == null) return
        reading?.cancel()
        val filter = mutable.value.filter
        mutable.value = mutable.value.let { it.copy(loading = true, loadingMore = false, error = null, refused = false,
            cases = it.cases?.takeIf { _ -> keep }, nextBefore = it.nextBefore?.takeIf { _ -> keep }) }
        reading = viewModelScope.launch {
            try {
                val page = operations.cases(session.awaitReady(identity), filter)
                mutable.value = mutable.value.let { it.copy(loading = false, cases = page.cases, nextBefore = page.nextBefore, limit = null,
                    open = if (filter == CaseFilter()) OpenReports(page.cases.size, page.nextBefore != null) else it.open) }
            } catch (failure: ApiFailure) { failed(failure) }
        }
    }

    fun more() {
        val value = mutable.value
        val before = value.nextBefore ?: return
        if (identity == null || value.loading || value.loadingMore) return
        mutable.value = value.copy(loadingMore = true, error = null)
        reading = viewModelScope.launch {
            try {
                val page = operations.cases(session.awaitReady(identity), value.filter, before)
                mutable.value = mutable.value.let { it.copy(loadingMore = false, cases = it.cases.orEmpty() + page.cases, nextBefore = page.nextBefore, limit = null) }
            } catch (failure: ApiFailure) { failed(failure) }
        }
    }

    private fun failed(failure: ApiFailure) {
        mutable.value = mutable.value.let { val idle = it.copy(loading = false, loadingMore = false)
            when {
                failure.isRateBudgetRefusal() -> idle.copy(refusals = it.refusals + 1, limit = RateLimitNotice(RateBudget.MODERATION_QUEUE, failure.retryAfterSeconds != null))
                failure.status == 403 -> ReportQueueUi(refused = true)
                else -> idle.copy(error = failure)
            } }
    }

    /** The screen is gone for good: the next visit starts with the open reports. */
    fun leave() { reading?.cancel(); mutable.value = ReportQueueUi(open = mutable.value.open) }

    companion object {
        fun factory(operations: ReportCaseOperations): ViewModelProvider.Factory = viewModelFactory { initializer { ReportQueueViewModel(operations) } }
    }
}
