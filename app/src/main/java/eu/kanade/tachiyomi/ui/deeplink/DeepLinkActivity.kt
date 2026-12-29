package eu.kanade.tachiyomi.ui.deeplink

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.core.content.IntentCompat
import eu.kanade.tachiyomi.ui.main.MainActivity

class DeepLinkActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        intent.apply {
            flags = flags or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
            if (action == Intent.ACTION_SEND && type?.startsWith("image/") == true) {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (clipData == null) {
                    IntentCompat.getParcelableExtra(this, Intent.EXTRA_STREAM, Uri::class.java)?.let { uri ->
                        clipData = ClipData.newRawUri(null, uri)
                    }
                }
            }
            setClass(applicationContext, MainActivity::class.java)
        }
        startActivity(intent)
        finish()
    }
}
