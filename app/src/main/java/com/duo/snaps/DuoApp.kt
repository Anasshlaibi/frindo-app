package com.duo.snaps

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.VideoFrameDecoder
import com.duo.snaps.data.Repository
import com.google.firebase.FirebaseApp

object Graph { lateinit var repo: Repository }

class DuoApp : Application(), ImageLoaderFactory {
    override fun onCreate() {
        super.onCreate()
        FirebaseApp.initializeApp(this)
        Graph.repo = Repository(this)
    }

    // Video frame decoder lets Coil show thumbnails of videos in the Memory Vault.
    override fun newImageLoader() = ImageLoader.Builder(this)
        .components { add(VideoFrameDecoder.Factory()) }
        .crossfade(true)
        .build()
}
