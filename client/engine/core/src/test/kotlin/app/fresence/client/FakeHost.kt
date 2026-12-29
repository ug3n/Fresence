package app.fresence.client

import app.fresence.client.crypto.sha256
import com.google.crypto.tink.subtle.Ed25519Sign
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

const val RELEASES = "/ug3n/Fresence/releases"
const val RELEASE_TAG = "v1.2.0"

// A plain HTTP/1.1 host answering fixed paths: chess.com, Google Photos pages, the ops process, GitHub.
open class FakeHost : AutoCloseable {
    val files = ConcurrentHashMap<String, ByteArray>()
    val statuses = ConcurrentHashMap<String, Int>()
    val redirects = ConcurrentHashMap<String, String>()
    val moved = ConcurrentHashMap<String, String>()
    val retryAfters = ConcurrentHashMap<String, String>()
    val requests = ConcurrentHashMap<String, Int>()
    val queries = ConcurrentHashMap<String, String>()
    val authorizations = ConcurrentHashMap<String, String>()
    val clientHeaders = ConcurrentHashMap<String, String>()
    val traceparents: MutableList<String> = Collections.synchronizedList(mutableListOf())
    val grpcStatuses = ConcurrentHashMap<String, Int>()
    val unanswered: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { exchange ->
            val path = exchange.requestURI.path
            requests.merge(path, 1, Int::plus)
            queries[path] = exchange.requestURI.rawQuery.orEmpty()
            exchange.requestHeaders.getFirst("Authorization")?.let { authorizations[path] = it }
            exchange.requestHeaders.getFirst("Fresence-Client")?.let { clientHeaders[path] = it }
            exchange.requestHeaders.getFirst("traceparent")?.let { traceparents += it }
            val grpcStatus = grpcStatuses[path]
            val movedTo = moved[path]
            val redirect = redirects[path]
            val body = files[path]
            val status = statuses[path]
            when {
                unanswered.remove(path) -> Unit
                grpcStatus != null -> {
                    exchange.responseHeaders.add("Content-Type", "application/grpc")
                    exchange.responseHeaders.add("grpc-status", grpcStatus.toString())
                    exchange.sendResponseHeaders(200, -1)
                }
                movedTo != null -> {
                    exchange.responseHeaders.add("Location", movedTo)
                    exchange.sendResponseHeaders(301, -1)
                }
                redirect != null -> {
                    exchange.responseHeaders.add("Location", redirect)
                    exchange.sendResponseHeaders(302, -1)
                }
                status != null -> {
                    retryAfters[path]?.let { exchange.responseHeaders.add("Retry-After", it) }
                    exchange.sendResponseHeaders(status, -1)
                }
                body == null -> exchange.sendResponseHeaders(404, -1)
                else -> {
                    exchange.sendResponseHeaders(200, body.size.toLong())
                    exchange.responseBody.use { it.write(body) }
                }
            }
            exchange.close()
        }
        start()
    }

    val url = "http://127.0.0.1:${server.address.port}"

    fun serve(path: String, body: String) {
        files[path] = body.encodeToByteArray()
    }

    override fun close() = server.stop(0)
}

// Release files signed with a key of the test, as public-release.yml does.
class FakeReleaseHost : FakeHost() {
    val keys: Ed25519Sign.KeyPair = Ed25519Sign.KeyPair.newKeyPair()

    fun publish(
        binaries: Map<String, ByteArray>,
        checksums: String = listed(binaries),
        sig: ByteArray = Ed25519Sign(keys.privateKey).sign(checksums.encodeToByteArray()),
        served: Map<String, ByteArray> = binaries,
        tag: String = RELEASE_TAG,
    ) {
        redirects["$RELEASES/latest"] = "$url$RELEASES/tag/$tag"
        val download = "$RELEASES/download/$tag"
        served.forEach { (name, body) -> files["$download/$name"] = body }
        files["$download/checksums.txt"] = checksums.encodeToByteArray()
        files["$download/checksums.txt.sig"] = sig
    }

    fun listed(binaries: Map<String, ByteArray>, tag: String = RELEASE_TAG) =
        binaries.entries.joinToString("") { (name, body) -> "${sha256(body).toHexString()}  $name\n" } + "release  $tag\nfloor  ${tag.removePrefix("v")}\n"

    fun signedByAnotherKey(checksums: String): ByteArray = Ed25519Sign(Ed25519Sign.KeyPair.newKeyPair().privateKey).sign(checksums.encodeToByteArray())
}
