package com.cleo.cleos.ai

import android.net.DnsResolver
import android.os.CancellationSignal
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Dns
import java.net.InetAddress
import java.net.UnknownHostException
import kotlin.coroutines.resume

/** Repeat a failed lookup on Android's current default route without its cached answer. */
internal class ChatGptDns(
    private val system: Dns = Dns.SYSTEM,
    private val fresh: (String) -> List<InetAddress> = ::freshAndroidDns,
) : Dns {
    override fun lookup(hostname: String): List<InetAddress> = try {
        system.lookup(hostname)
    } catch (failure: UnknownHostException) {
        if (hostname != "auth.openai.com" && hostname != "api.openai.com") throw failure
        fresh(hostname).ifEmpty { throw failure }
    }
}

private fun freshAndroidDns(hostname: String): List<InetAddress> = runBlocking {
    withTimeoutOrNull(4_000) {
        suspendCancellableCoroutine { continuation ->
            val cancel = CancellationSignal()
            continuation.invokeOnCancellation { cancel.cancel() }
            DnsResolver.getInstance().query(
                null, hostname, DnsResolver.FLAG_NO_CACHE_LOOKUP,
                Runnable::run, cancel, object : DnsResolver.Callback<List<InetAddress>> {
                    override fun onAnswer(answer: List<InetAddress>, rcode: Int) {
                        continuation.resume(if (rcode == 0) answer else emptyList())
                    }

                    override fun onError(error: DnsResolver.DnsException) {
                        continuation.resume(emptyList())
                    }
                },
            )
        }
    }.orEmpty()
}
