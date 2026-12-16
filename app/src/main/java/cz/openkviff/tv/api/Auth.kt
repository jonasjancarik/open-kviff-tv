package cz.openkviff.tv.api

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import kotlin.random.Random

/**
 * Sign-in the way the official Tivio TV apps do it: the TV creates a short-lived
 * "invite" with an 8-digit code, the viewer confirms that code on kviff.tv/pair
 * while signed in, and the invite then carries a token that signs the TV in.
 */
class Auth(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("auth", Context.MODE_PRIVATE)
    private val mutex = Mutex()

    val deviceId: String = prefs.getString("deviceId", null) ?: UUID.randomUUID().toString().also {
        prefs.edit().putString("deviceId", it).apply()
    }

    val signedIn: Boolean get() = prefs.getString("refreshToken", null) != null && !prefs.getBoolean("anonymous", false)
    val email: String? get() = prefs.getString("email", null)
    val name: String? get() = prefs.getString("name", null)

    /** Sign-in id of the viewer, read from the stored token. */
    val uid: String? get() = claim("user_id")

    /** Id of the viewer's Tivio user record (users/<id>), a claim in the token. */
    val tivioUserId: String? get() = claim("tivioUserId")

    private fun claim(name: String): String? = if (!signedIn) null else prefs.getString("idToken", null)
        ?.let { jwtClaims(it).optString(name).ifBlank { null } }

    /** The account profile whose lists the app shows; null until known. */
    var profileId: String?
        get() = prefs.getString("profileId", null)
        set(v) { prefs.edit().putString("profileId", v).apply() }

    fun signOut() {
        prefs.edit().remove("idToken").remove("refreshToken").remove("expiresAt").remove("email")
            .remove("name").remove("tenantId").remove("anonymous").remove("profileId").apply()
    }

    /** A valid ID token of the signed-in viewer, refreshed when needed; null when signed out. */
    suspend fun idToken(): String? = mutex.withLock {
        if (prefs.getString("refreshToken", null) == null) return null
        if (prefs.getBoolean("anonymous", false)) return null
        val token = prefs.getString("idToken", null)
        if (token != null && System.currentTimeMillis() < prefs.getLong("expiresAt", 0) - 120_000) return token
        refresh()
    }

    /**
     * Token for starting playback. A signed-in viewer uses their own account; otherwise an
     * anonymous account, as kviff.tv creates for every visitor. Since December 2026 the service
     * refuses to start even free videos for a caller with no account at all.
     */
    suspend fun playbackToken(): String? {
        idToken()?.let { return it }
        return mutex.withLock {
            try {
                anonymousToken()
            } catch (e: Exception) {
                Log.w(TAG, "Anonymous session failed: $e")
                null
            }
        }
    }

    private suspend fun refresh(): String? {
        val refreshToken = prefs.getString("refreshToken", null) ?: return null
        val resp = Http.request(
            "https://securetoken.googleapis.com/v1/token?key=${Tivio.API_KEY}", "POST",
            form = mapOf("grant_type" to "refresh_token", "refresh_token" to refreshToken),
        )
        if (!resp.ok) {
            Log.w(TAG, "Token refresh failed: ${resp.code} ${resp.body.take(200)}")
            if (resp.code in 400..403) signOut()
            return null
        }
        val j = resp.json()
        val id = j.optString("id_token")
        prefs.edit()
            .putString("idToken", id)
            .putString("refreshToken", j.optString("refresh_token", refreshToken))
            .putLong("expiresAt", System.currentTimeMillis() + j.optString("expires_in", "3600").toLong() * 1000)
            .apply()
        return id
    }

    private suspend fun signInWithCustomToken(customToken: String, anonymous: Boolean) {
        val tenant = jwtClaims(customToken).optString("tenant_id").ifBlank { Tivio.TENANT_ID }
        val resp = Http.request(
            "https://identitytoolkit.googleapis.com/v1/accounts:signInWithCustomToken?key=${Tivio.API_KEY}", "POST",
            JSONObject().put("token", customToken).put("returnSecureToken", true).put("tenantId", tenant),
        )
        if (!resp.ok) {
            Log.w(TAG, "signInWithCustomToken failed: ${resp.code} ${resp.body.take(300)}")
            throw ApiException("AUTH", "Přihlášení se nepodařilo dokončit (${resp.code}).", resp.code)
        }
        val j = resp.json()
        val id = j.optString("idToken")
        val claims = jwtClaims(id)
        prefs.edit()
            .putString("idToken", id)
            .putString("refreshToken", j.optString("refreshToken"))
            .putLong("expiresAt", System.currentTimeMillis() + j.optString("expiresIn", "3600").toLong() * 1000)
            .putString("tenantId", tenant)
            .putString("email", claims.optString("email").ifBlank { null })
            .putString("name", claims.optString("name").ifBlank { null })
            .putBoolean("anonymous", anonymous)
            .apply()
        Log.i(TAG, "Signed in (anonymous=$anonymous, tenant=$tenant)")
    }

    /** Anonymous session for playback without sign-in, and for invites if the service asks for one. */
    private suspend fun anonymousToken(): String {
        if (prefs.getBoolean("anonymous", false)) {
            val token = prefs.getString("idToken", null)
            if (token != null && System.currentTimeMillis() < prefs.getLong("expiresAt", 0) - 120_000) return token
            refresh()?.let { return it }
        }
        val result = Tivio.call(
            "signUpWithTenant",
            JSONObject().put("tenantId", Tivio.TENANT_ID).put("organizationId", Tivio.ORG_ID).put("isAnonymous", true),
        )
        val custom = when (result) {
            is String -> result
            is JSONObject -> result.optString("token").ifBlank { result.optString("customToken") }
            else -> ""
        }
        if (custom.isBlank()) throw ApiException("AUTH", "Nepodařilo se připravit přihlášení.")
        signInWithCustomToken(custom, anonymous = true)
        return prefs.getString("idToken", null)!!
    }

    // ---- Pairing invite --------------------------------------------------------------------

    class Invite(val docId: String, val code: String, val bearer: String?)

    private fun inviteUrl(docId: String? = null, extra: String = "") =
        "https://firestore.googleapis.com/v1/projects/tivio-production/databases/(default)/documents/invites" +
            (if (docId != null) "/$docId" else "") + "?key=${Tivio.API_KEY}$extra"

    suspend fun createInvite(): Invite {
        val code = (1..8).joinToString("") { Random.nextInt(10).toString() }
        val fields = JSONObject()
            .put("code", JSONObject().put("stringValue", code))
            .put("created", JSONObject().put("timestampValue", nowIso()))
            .put("organizationRef", JSONObject().put("referenceValue",
                "projects/tivio-production/databases/(default)/documents/${Tivio.ORG_PATH}"))
            .put("state", JSONObject().put("stringValue", "NEW"))
            .put("type", JSONObject().put("stringValue", "SINGLE_SIGN_ON"))
        val body = JSONObject().put("fields", fields)

        var bearer: String? = null
        var resp = Http.request(inviteUrl(), "POST", body)
        if (resp.code == 401 || resp.code == 403) {
            Log.i(TAG, "Invite needs a session (${resp.code}), signing in anonymously")
            bearer = anonymousToken()
            resp = Http.request(inviteUrl(), "POST", body, headers = mapOf("Authorization" to "Bearer $bearer"))
        }
        if (!resp.ok) {
            Log.w(TAG, "createInvite failed: ${resp.code} ${resp.body.take(300)}")
            throw ApiException("INVITE", "Přihlašovací kód se nepodařilo vytvořit (${resp.code}).", resp.code)
        }
        val docId = resp.json().optString("name").substringAfterLast('/')
        Log.i(TAG, "Created pairing invite")
        return Invite(docId, code, bearer)
    }

    /** Returns true once the viewer confirmed the code and this TV is signed in. */
    suspend fun pollInvite(invite: Invite): Boolean {
        val headers = invite.bearer?.let { mapOf("Authorization" to "Bearer $it") } ?: emptyMap()
        val resp = Http.request(inviteUrl(invite.docId), headers = headers)
        if (!resp.ok) {
            if (resp.code == 404) throw ApiException("EXPIRED", "Kód vypršel.")
            return false
        }
        val fields = resp.json().optJSONObject("fields") ?: return false
        val state = fields.optJSONObject("state")?.optString("stringValue")
        if (state == "CANCELLED" || state == "EXPIRED") throw ApiException("EXPIRED", "Kód vypršel.")
        if (state != "CLOSED") return false
        val payload = fields.optJSONObject("payload")
        val token = payload?.optJSONObject("mapValue")?.optJSONObject("fields")
            ?.optJSONObject("token")?.optString("stringValue")
            ?: payload?.optString("stringValue")
        if (token.isNullOrBlank()) return false
        signInWithCustomToken(token, anonymous = false)
        return true
    }

    suspend fun cancelInvite(invite: Invite) {
        runCatching {
            val headers = invite.bearer?.let { mapOf("Authorization" to "Bearer $it") } ?: emptyMap()
            Http.request(
                inviteUrl(invite.docId, "&updateMask.fieldPaths=state"), "PATCH",
                JSONObject().put("fields", JSONObject().put("state", JSONObject().put("stringValue", "CANCELLED"))),
                headers = headers,
            )
        }
    }

    private fun nowIso(): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())

    private fun jwtClaims(jwt: String): JSONObject = runCatching {
        val part = jwt.split('.')[1]
        JSONObject(String(Base64.decode(part, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)))
    }.getOrElse { JSONObject() }
}
