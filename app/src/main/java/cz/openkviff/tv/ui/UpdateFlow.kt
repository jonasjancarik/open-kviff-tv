package cz.openkviff.tv.ui

import android.app.Activity
import android.util.Log
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import cz.openkviff.tv.App
import cz.openkviff.tv.api.TAG
import cz.openkviff.tv.data.Updates
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** The dialogs for a new version: offer, the one-time install permission, download, install. */
object UpdateFlow {
    /** Set while the viewer is in the system screen allowing installs, to carry on afterwards. */
    private var waitingForPermission: Updates.Release? = null

    private fun updates(a: Activity) = (a.application as App).updates

    fun <A> offer(a: A, r: Updates.Release, fromHome: Boolean) where A : Activity, A : LifecycleOwner {
        val notes = r.notes.lines().filter { it.isNotBlank() }.joinToString("\n").take(500)
        TvDialog(a, "Je k dispozici nová verze Open KVIFF ${r.version}",
            listOfNotNull(notes.ifBlank { null }, "Teď máte verzi ${updates(a).currentVersion}.").joinToString("\n\n"))
            .apply {
                button("Nainstalovat") { start(a, r) }
                button(if (fromHome) "Teď ne" else "Zpět") { if (fromHome) updates(a).decline(r) }
            }.show()
    }

    private fun <A> start(a: A, r: Updates.Release) where A : Activity, A : LifecycleOwner {
        val u = updates(a)
        if (!u.canInstall()) {
            TvDialog(a, "Povolte instalaci aktualizací",
                "Televize se zeptá, jestli smí Open KVIFF instalovat aplikace. Zapněte to u Open KVIFF " +
                    "a pak se vraťte tlačítkem Zpět. Stačí to udělat jednou.")
                .apply {
                    button("Otevřít nastavení") { waitingForPermission = r; u.openInstallPermission(a) }
                    button("Zrušit")
                }.show()
            return
        }
        download(a, r)
    }

    /** Call from onResume: continues once the viewer has allowed installs. */
    fun <A> resume(a: A) where A : Activity, A : LifecycleOwner {
        val r = waitingForPermission ?: return
        waitingForPermission = null
        if (updates(a).canInstall()) download(a, r)
    }

    private fun <A> download(a: A, r: Updates.Release) where A : Activity, A : LifecycleOwner {
        val d = TvDialog(a, "Stahuji verzi ${r.version}", "Připravuji…")
        var job: Job? = null
        d.button("Zrušit") { job?.cancel() }
        d.show()
        job = a.lifecycleScope.launch {
            try {
                val file = updates(a).download(r) { pct -> d.body.text = if (pct >= 0) "$pct %" else "Stahuji…" }
                d.dialog.dismiss()
                updates(a).install(a, file)
            } catch (e: CancellationException) {
                d.dialog.dismiss()
            } catch (e: Exception) {
                Log.w(TAG, "Update download failed: $e")
                d.dialog.dismiss()
                TvDialog(a, "Aktualizaci se nepodařilo stáhnout",
                    if (e.message == "checksum") "Stažený soubor neodpovídá vydání na GitHubu, proto se neinstaloval."
                    else "Zkontrolujte připojení k internetu a zkuste to znovu.")
                    .apply {
                        button("Zkusit znovu") { download(a, r) }
                        button("Zavřít")
                    }.show()
            }
        }
    }
}
