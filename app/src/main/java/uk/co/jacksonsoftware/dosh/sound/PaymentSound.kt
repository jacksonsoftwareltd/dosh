package uk.co.jacksonsoftware.dosh.sound

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import uk.co.jacksonsoftware.dosh.R

/** Plays the coin-drop sound when a payment completes. Uses the media volume. */
class PaymentSound(context: Context) {
    private val pool = SoundPool.Builder()
        .setMaxStreams(1)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build(),
        )
        .build()
    private val coinDrop = pool.load(context, R.raw.coin_drop, 1)

    fun play() {
        pool.play(coinDrop, 1f, 1f, 1, 0, 1f)
    }
}
