package app.fresence.client

import app.fresence.client.catalog.OpenMeteo
import app.fresence.client.catalog.WeatherUrls
import app.fresence.client.collect.Collector
import app.fresence.client.crypto.Argon2id
import app.fresence.client.crypto.BouncyCastleArgon2id
import app.fresence.client.integrations.KeyProvider
import app.fresence.client.media.ClipThumbnails
import app.fresence.client.media.ClipTrimmer
import app.fresence.client.refresh.RefreshSetup
import app.fresence.client.rpc.DEFAULT_READ_TIMEOUT
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.PhotoEncoder
import app.fresence.client.runtime.undoneOnFailure
import app.fresence.client.stickers.EXCHANGE_LIFE_ONCE_SEEN
import app.fresence.client.store.Stores
import app.fresence.client.tiles.drawings.drawingGap
import app.fresence.model.DeviceId
import app.fresence.model.MediaRef
import fresence.content.v1.Layout
import fresence.delivery.v1.DeliveryServiceClient
import fresence.identity.v1.AccountServiceClient
import fresence.identity.v1.SessionServiceClient
import fresence.media.v1.MediaServiceClient
import fresence.rooms.v1.RoomServiceClient
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File
import java.time.Duration
import javax.crypto.SecretKey
import kotlin.random.Random

// Builds the core for the Android and desktop roots; the constructor holds what differs from production:
// the desktop passes keyProviders and refresh from the fresence.iqair-api property, tests the rest.
// wrapAccountService, wrapRoomService and wrapSessionService wrap the account, room and sign-in clients, wrapFeedService the client that puts
// feed ops and sends mail, wrapStream the delivery stream client, wrapMediaService the client of media operations,
// wrapMediaHttp the client of media bytes, argon2 the Argon2id of the registration proof (Android passes the JNI one), weatherUrls points the weather fetch at a test host, publicSourceRandom fixes the slot offset,
// exchangeLifeOnceSeen how long an exchange stays after its look, wrapExchangePhotos the exchange photos the download list is built from,
// tileDrawingGap how long a device waits before it writes a tile drawing its siblings may write too.
class CoreGraph(
    val weatherUrls: WeatherUrls = OpenMeteo,
    val publicSourceRandom: Random = Random.Default,
    val keyProviders: Map<String, KeyProvider>? = null,
    val refresh: RefreshSetup = RefreshSetup(),
    val wrapAccountService: (AccountServiceClient) -> AccountServiceClient = { it },
    val wrapRoomService: (RoomServiceClient) -> RoomServiceClient = { it },
    val wrapSessionService: (SessionServiceClient) -> SessionServiceClient = { it },
    val wrapFeedService: (DeliveryServiceClient) -> DeliveryServiceClient = { it },
    val wrapStream: (DeliveryServiceClient) -> DeliveryServiceClient = { it },
    val wrapMediaService: (MediaServiceClient) -> MediaServiceClient = { it },
    val wrapMediaHttp: (OkHttpClient) -> OkHttpClient = { it },
    val readTimeout: Duration = DEFAULT_READ_TIMEOUT,
    val argon2: Argon2id = BouncyCastleArgon2id(),
    val exchangeLifeOnceSeen: ClosedRange<kotlin.time.Duration> = EXCHANGE_LIFE_ONCE_SEEN,
    val wrapExchangePhotos: (Flow<List<MediaRef>?>) -> Flow<List<MediaRef>?> = { it },
    val tileDrawingGap: () -> kotlin.time.Duration = { drawingGap(Random.Default) },
) {
    // Opens the stores in dir (disk reads: call it off the main thread), then builds the Core over them.
    fun core(
        env: CoreEnv,
        dir: File,
        oldIn: List<File>,
        mediaDir: File,
        key: () -> SecretKey,
        platform: (Stores) -> CorePlatform,
        collector: Collector? = null,
        thumbnails: ClipThumbnails? = null,
        trimmer: ClipTrimmer? = null,
        photos: PhotoEncoder? = null,
        copiesDir: File? = null,
        starterLayouts: suspend (DeviceId) -> List<Layout> = { emptyList() },
    ): Core {
        val stores = Stores.open(env, dir, oldIn, mediaDir, copiesDir, key = key)
        return undoneOnFailure({ env.scope.launch(start = CoroutineStart.UNDISPATCHED) { stores.close() } }) {
            Core(env, stores, platform(stores), collector, thumbnails, trimmer, photos, this, starterLayouts)
        }
    }
}
