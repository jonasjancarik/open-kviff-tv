package cz.openkviff.tv.ui

import android.graphics.Bitmap
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import cz.openkviff.tv.App
import cz.openkviff.tv.R
import cz.openkviff.tv.api.ApiException
import cz.openkviff.tv.api.Auth
import cz.openkviff.tv.api.TAG
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AccountActivity : ComponentActivity() {
    private val auth get() = (application as App).auth
    private lateinit var heading: TextView
    private lateinit var body: TextView
    private lateinit var code: TextView
    private lateinit var qr: ImageView
    private lateinit var primary: Button
    private lateinit var secondary: Button
    private var pairing: Job? = null
    private var invite: Auth.Invite? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_account)
        heading = findViewById(R.id.heading)
        body = findViewById(R.id.body)
        code = findViewById(R.id.code)
        qr = findViewById(R.id.qr)
        primary = findViewById(R.id.primary)
        secondary = findViewById(R.id.secondary)
        render()
    }

    private fun render() {
        code.visibility = View.GONE
        qr.visibility = View.GONE
        secondary.visibility = View.GONE
        if (auth.signedIn) {
            heading.text = "Jste přihlášeni"
            body.text = listOfNotNull(auth.name, auth.email).joinToString("\n").ifBlank { "Účet KVIFF.TV" } +
                "\n\nFilmy z vašeho předplatného můžete přehrávat."
            primary.text = "Hotovo"
            primary.setOnClickListener { finish() }
            secondary.text = "Odhlásit se"
            secondary.visibility = View.VISIBLE
            secondary.setOnClickListener {
                // The lists now belong to the account, so they leave the TV with it.
                auth.signOut(); (application as App).want.clear(); (application as App).watch.clear(); render()
            }
        } else {
            heading.text = "Přihlášení k účtu KVIFF.TV"
            body.text = "Volná videa jdou pustit i bez přihlášení. Filmy z předplatného se přehrají, " +
                "až tuto televizi propojíte se svým účtem.\n\nPo stisknutí tlačítka se ukáže kód, " +
                "který zadáte na telefonu nebo počítači."
            primary.text = "Získat přihlašovací kód"
            primary.setOnClickListener { startPairing() }
        }
        primary.requestFocus()
    }

    private fun startPairing() {
        pairing?.cancel()
        primary.text = "Zrušit"
        primary.setOnClickListener { stopPairing(); render() }
        heading.text = "Propojení televize s účtem"
        body.text = "Připravuji kód…"
        pairing = lifecycleScope.launch {
            try {
                while (isActive) {
                    val inv = auth.createInvite()
                    invite = inv
                    showCode(inv.code)
                    // The official apps rotate the code every 5 minutes; check every 2 seconds.
                    val until = System.currentTimeMillis() + 5 * 60_000
                    while (isActive && System.currentTimeMillis() < until) {
                        delay(2_000)
                        val done = try {
                            auth.pollInvite(inv)
                        } catch (e: ApiException) {
                            if (e.status == "EXPIRED") break else { Log.w(TAG, "Poll: $e"); false }
                        }
                        if (done) {
                            invite = null
                            render()
                            return@launch
                        }
                    }
                    auth.cancelInvite(inv)
                }
            } catch (e: ApiException) {
                heading.text = "Přihlášení se nepodařilo"
                body.text = e.message
                code.visibility = View.GONE
                qr.visibility = View.GONE
                primary.text = "Zkusit znovu"
                primary.setOnClickListener { startPairing() }
            }
        }
    }

    private fun showCode(c: String) {
        heading.text = "Propojení televize s účtem"
        body.text = "1. Na telefonu nebo počítači otevřete kviff.tv/pair (nebo načtěte QR kód).\n" +
            "2. Přihlaste se ke svému účtu KVIFF.TV.\n" +
            "3. Zadejte tento kód:"
        code.text = c.substring(0, 4) + " " + c.substring(4)
        code.visibility = View.VISIBLE
        if (qr.drawable == null) qr.setImageBitmap(qrBitmap("https://kviff.tv/pair", 220))
        qr.visibility = View.VISIBLE
    }

    private fun stopPairing() {
        pairing?.cancel()
        pairing = null
        val inv = invite ?: return
        invite = null
        lifecycleScope.launch { withContext(NonCancellable) { auth.cancelInvite(inv) } }
    }

    override fun onStop() {
        super.onStop()
        if (pairing?.isActive == true) {
            stopPairing()
            render()
        }
    }

    private fun qrBitmap(text: String, sizeDp: Int): Bitmap {
        val size = (sizeDp * resources.displayMetrics.density).toInt()
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 0))
        val pixels = IntArray(size * size)
        for (y in 0 until size) for (x in 0 until size) {
            pixels[y * size + x] = if (matrix[x, y]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
        return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.RGB_565)
    }
}
