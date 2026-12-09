package io.github.thiesi.chitchat.core.network

import java.io.IOException
import java.io.InterruptedIOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.EventListener
import okhttp3.Interceptor
import okhttp3.Response

/**
 * #426: how long an idle pooled connection is kept. Apache's KeepAliveTimeout defaults to 5 s, and both servers close an
 * idle HTTP/1.1 connection then. OkHttp checks a pooled socket thoroughly only before a non-GET after 10 s idle, so a
 * request on a socket the server already closed fails with no byte read (an end of stream). Dropping connections before
 * the server does covers every method, POSTs included, without replaying anything.
 */
internal const val POOL_KEEP_ALIVE_SECONDS = 3L

internal fun sessionConnectionPool() = ConnectionPool(5, POOL_KEEP_ALIVE_SECONDS, TimeUnit.SECONDS)

/** OkHttp's own facts about one call's current attempt; no request data, nothing logged. */
private class AttemptFacts {
    @Volatile var connected = false // connectStart: this attempt opened a new socket (not a reused one).
    @Volatile var responded = false // responseHeadersStart: a status line was read (OkHttp emits it after parsing).
    fun reset() { connected = false; responded = false }
}

private fun Call.attemptFacts() = tag(AttemptFacts::class) { AttemptFacts() }

/** Records [AttemptFacts] for [StaleGetRetry]. Stateless; the facts live on each call's own tag. */
internal object StaleSocketEvents : EventListener() {
    override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) {
        call.attemptFacts().connected = true
    }
    override fun responseHeadersStart(call: Call) { call.attemptFacts().responded = true }
}

/**
 * #426 backstop for a server whose keep-alive is even shorter than [POOL_KEEP_ALIVE_SECONDS]: a GET is sent once more,
 * exactly once, only when its attempt failed with an IOException on a reused connection before any response was read,
 * and the call isn't cancelled. A GET is idempotent (the event stream's too: settled resume replays from its position).
 * Never any other method: a POST is never retried or replayed. A timeout is not a stale socket and is not retried.
 */
internal object StaleGetRetry : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val facts = chain.call().attemptFacts()
        facts.reset()
        try {
            return chain.proceed(chain.request())
        } catch (failure: IOException) {
            if (!retriable(chain, facts, failure)) throw failure
        }
        facts.reset()
        return chain.proceed(chain.request())
    }

    private fun retriable(chain: Interceptor.Chain, facts: AttemptFacts, failure: IOException) =
        chain.request().method == "GET" && chain.request().body == null && !chain.call().isCanceled() &&
            !facts.connected && !facts.responded && failure !is ApiFailure && failure !is InterruptedIOException
}
