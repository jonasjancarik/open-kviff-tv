package cz.openkviff.tv

import android.app.Application
import android.graphics.Bitmap
import android.os.Process
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.allowHardware
import coil3.request.bitmapConfig
import cz.openkviff.tv.api.Auth
import cz.openkviff.tv.api.Http
import cz.openkviff.tv.data.AccountLists
import cz.openkviff.tv.data.ScreenCache
import cz.openkviff.tv.data.Updates
import cz.openkviff.tv.data.WantStore
import cz.openkviff.tv.data.WatchStore
import kotlinx.coroutines.asCoroutineDispatcher
import okio.Path.Companion.toOkioPath
import java.util.concurrent.Executors

class App : Application(), SingletonImageLoader.Factory {
    lateinit var auth: Auth private set
    lateinit var watch: WatchStore private set
    lateinit var want: WantStore private set
    lateinit var screens: ScreenCache private set
    lateinit var accountLists: AccountLists private set
    lateinit var updates: Updates private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        Http.init(cacheDir)
        auth = Auth(this)
        watch = WatchStore(this)
        want = WantStore(this)
        screens = ScreenCache(this)
        accountLists = AccountLists(this)
        updates = Updates(this)
    }

    // Image settings tuned for a slow TV: 16-bit bitmaps (half the memory and upload
    // bandwidth of ARGB_8888), no cross-fade, a modest memory cache and a disk cache
    // so posters seen before never hit the network again.
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { Http.client })) }
            .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.20).build() }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("img").toOkioPath())
                    .maxSizeBytes(80L * 1024 * 1024)
                    .build()
            }
            // Posters decode on two low-priority threads, so scrolling and drawing
            // always win the CPU on a slow TV.
            .decoderCoroutineContext(
                Executors.newFixedThreadPool(2) { r ->
                    Thread({
                        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                        r.run()
                    }, "poster-decode")
                }.asCoroutineDispatcher()
            )
            .bitmapConfig(Bitmap.Config.RGB_565)
            .allowHardware(false)
            .build()

    companion object {
        lateinit var instance: App private set
    }
}
