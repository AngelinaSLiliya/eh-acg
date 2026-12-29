package com.ehgallery.app.data.net

import android.content.Context
import android.os.Build
import coil.ImageLoader
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import coil.disk.DiskCache
import coil.memory.MemoryCache
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

object EhHttp {
    const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    const val GALLERY_REFERER = "https://e-hentai.org/"
    private const val ACCEPT =
        "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,image/apng,*/*;q=0.8"

    /**
     * @param leadingInterceptors interceptors added before the app's header
     * interceptor. 1.2 passes the global [com.ehgallery.app.data.dedupe.NetworkPauseGate]
     * here so a persisted rate-limit/ban pause stops HTML, API, gdata and Coil
     * image requests alike.
     */
    fun createClient(
        cookieStore: CookieStore,
        leadingInterceptors: List<Interceptor> = emptyList(),
    ): OkHttpClient {
        val dispatcher = Dispatcher().apply {
            maxRequests = 48
            maxRequestsPerHost = 8
        }
        return OkHttpClient.Builder()
            .cookieJar(cookieStore)
            .dispatcher(dispatcher)
            .connectionPool(ConnectionPool(6, 5, TimeUnit.MINUTES))
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .callTimeout(60, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .followSslRedirects(true)
            .apply {
                for (interceptor in leadingInterceptors) addInterceptor(interceptor)
            }
            .addInterceptor { chain ->
                val original = chain.request()
                val builder = original.newBuilder()
                    .header("User-Agent", USER_AGENT)
                    .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
                if (original.header("Accept") == null) {
                    builder.header("Accept", ACCEPT)
                }
                if (original.header("Referer") == null) {
                    builder.header("Referer", GALLERY_REFERER)
                }
                chain.proceed(builder.build())
            }
            .build()
    }

    fun createImageLoader(context: Context, client: OkHttpClient): ImageLoader {
        val appContext = context.applicationContext
        return ImageLoader.Builder(appContext)
            .okHttpClient(client)
            // GIF/WebP animation support. ImageDecoderDecoder (API 28+) handles
            // GIF and animated WebP; GifDecoder (android.graphics.Movie) covers
            // GIF on API 26-27 (minSdk 26). Without this, Coil decodes only the
            // first frame, which looked like "GIF does not play".
            .components {
                if (Build.VERSION.SDK_INT >= 28) {
                    add(ImageDecoderDecoder.Factory())
                } else {
                    add(GifDecoder.Factory())
                }
            }
            // 1.0.7: image hosts may answer with Cache-Control: no-store /
            // max-age=0; respecting those headers kept previously viewed pages
            // out of Coil's disk cache, so scrolling back up re-downloaded them.
            // Always cache decoded page images on disk (the app's own download
            // store is separate and never cleared by this cache).
            .respectCacheHeaders(false)
            .memoryCache {
                MemoryCache.Builder(appContext)
                    .maxSizePercent(0.30)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(appContext.cacheDir.resolve("image_cache"))
                    .maxSizeBytes(512L * 1024L * 1024L)
                    .build()
            }
            .build()
    }
}
