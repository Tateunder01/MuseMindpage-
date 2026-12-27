package app.pdfreader.ui

import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.net.Uri
import android.view.Surface
import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

/** A silent bundled clip that starts by itself and repeats, like an animation. */
@Composable
fun LoopingVideo(resId: Int, modifier: Modifier = Modifier, onPosition: (Int) -> Unit = {}) {
    AndroidView(
        modifier = modifier,
        factory = { context ->
            TextureView(context).apply {
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    private var player: MediaPlayer? = null

                    private val tick = object : Runnable {
                        override fun run() {
                            player?.let { p -> runCatching { onPosition(p.currentPosition) } }
                            postDelayed(this, 200)
                        }
                    }

                    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
                        player = runCatching {
                            MediaPlayer().apply {
                                setDataSource(context, Uri.parse("android.resource://${context.packageName}/$resId"))
                                setSurface(Surface(texture))
                                setVolume(0f, 0f)
                                isLooping = true
                                setOnPreparedListener { it.start() }
                                prepareAsync()
                            }
                        }.getOrNull()
                        post(tick)
                    }

                    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit

                    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                        removeCallbacks(tick)
                        player?.release()
                        player = null
                        return true
                    }

                    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
                }
            }
        },
    )
}
