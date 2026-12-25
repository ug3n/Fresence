package app.fresence.client.catalog

import app.fresence.client.NextHarness
import app.fresence.client.RecordingLogger
import app.fresence.client.rpc.TokenCache
import app.fresence.client.rpc.buildGrpc
import app.fresence.client.rpc.buildHttp
import app.fresence.client.runtime.CoreDispatchers
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.SystemClock
import app.fresence.client.testDispatcher
import app.fresence.model.Updater
import fresence.catalog.v1.PackServiceClient
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.TestScope
import okhttp3.OkHttpClient

private const val CLIENT_VERSION = "0.1.0"

class CatalogWorld private constructor(val catalog: Catalog, val http: OkHttpClient, val log: RecordingLogger) {
    companion object {
        fun create(
            scope: TestScope,
            harness: NextHarness,
            feedbackIds: FeedbackIds = FeedbackIds { emptySet() },
            origin: String = harness.url,
            automaticUpdates: () -> Boolean = { true },
            updater: (OkHttpClient) -> Updater? = { null },
        ): CatalogWorld {
            val log = RecordingLogger()
            val dispatcher = scope.testDispatcher()
            val env = CoreEnv(scope.backgroundScope + dispatcher, CoreDispatchers.of(dispatcher), SystemClock, log)
            val http = buildHttp(harness.url, "desktop-linux/$CLIENT_VERSION", TokenCache(SystemClock))
            val catalog = Catalog(
                env,
                buildGrpc(http, harness.url).create(PackServiceClient::class),
                http,
                origin,
                feedbackIds,
                updater(http),
                automaticUpdates,
            )
            return CatalogWorld(catalog, http, log)
        }
    }
}
