package com.piperostool

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration

/** Syncs non-incognito tab/history preferences only for a PiperOS account linked to Google. */
internal object BrowserCloudSync {
    private const val DEVICE_PREFS = "PiperBrowserCloud"
    private const val DEVICE_KEY = "device_id"
    private const val COLLECTION = "browserSync"
    private const val DOCUMENT = "main"
    private const val MAX_DOCUMENT_BYTES = 700_000
    private val main = Handler(Looper.getMainLooper())
    private var pendingUpload: Runnable? = null

    fun attach(context: Context, store: BrowserSessionStore, onRemoteApplied: () -> Unit): ListenerRegistration? {
        val user = FirebaseAuth.getInstance().currentUser ?: return null
        if (user.providerData.none { it.providerId == "google.com" }) return null
        val app = context.applicationContext
        val deviceId = deviceId(app)
        val document = FirebaseFirestore.getInstance().collection("users").document(user.uid)
            .collection(COLLECTION).document(DOCUMENT)
        return document.addSnapshotListener { snapshot, error ->
            if (error != null || snapshot == null) return@addSnapshotListener
            if (!snapshot.exists()) {
                upload(document, store, deviceId)
                return@addSnapshotListener
            }
            val origin = snapshot.getString("originDevice").orEmpty()
            val remoteTime = snapshot.getLong("updatedAt") ?: 0L
            if (origin == deviceId) return@addSnapshotListener
            if (remoteTime < store.cloudUpdatedAt()) {
                upload(document, store, deviceId)
                return@addSnapshotListener
            }
            if (remoteTime == store.cloudUpdatedAt()) return@addSnapshotListener
            val fields = snapshot.data ?: return@addSnapshotListener
            if (store.applyCloudSnapshot(fields)) onRemoteApplied()
        }
    }

    fun scheduleUpload(context: Context, store: BrowserSessionStore) {
        val user = FirebaseAuth.getInstance().currentUser ?: return
        if (user.providerData.none { it.providerId == "google.com" }) return
        val app = context.applicationContext
        val id = deviceId(app)
        pendingUpload?.let(main::removeCallbacks)
        pendingUpload = Runnable {
            val latestUser = FirebaseAuth.getInstance().currentUser
            if (latestUser?.uid != user.uid || latestUser.providerData.none { it.providerId == "google.com" }) return@Runnable
            val document = FirebaseFirestore.getInstance().collection("users").document(user.uid)
                .collection(COLLECTION).document(DOCUMENT)
            upload(document, store, id)
        }.also { main.postDelayed(it, 1400L) }
    }

    private fun upload(document: com.google.firebase.firestore.DocumentReference, store: BrowserSessionStore, deviceId: String) {
        val payload = store.cloudSnapshot(deviceId).toMutableMap()
        payload["tabs"] = sanitizeJsonUrls(payload["tabs"] as? String ?: "[]")
        payload["history"] = sanitizeJsonUrls(payload["history"] as? String ?: "[]")
        val size = payload.values.sumOf { it.toString().length }
        if (size > MAX_DOCUMENT_BYTES) return
        document.set(payload)
    }

    private fun sanitizeJsonUrls(json: String): String = runCatching {
        val array = org.json.JSONArray(json)
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            item.optString("url").takeIf(String::isNotBlank)?.let { item.put("url", sanitizeUrl(it)) }
            item.optJSONArray("history")?.let { history ->
                for (historyIndex in 0 until history.length()) {
                    history.put(historyIndex, sanitizeUrl(history.optString(historyIndex)))
                }
            }
        }
        array.toString()
    }.getOrDefault("[]")

    private fun sanitizeUrl(value: String): String = runCatching {
        val uri = Uri.parse(value)
        val sensitiveNames = setOf("token", "access_token", "refresh_token", "auth", "code", "session", "password", "secret", "api_key", "key")
        val builder = uri.buildUpon().clearQuery().fragment(null)
        uri.queryParameterNames.filterNot { it.lowercase() in sensitiveNames }.forEach { name ->
            uri.getQueryParameters(name).forEach { builder.appendQueryParameter(name, it) }
        }
        builder.build().toString()
    }.getOrDefault(value)

    private fun deviceId(context: Context): String {
        val prefs = context.getSharedPreferences(DEVICE_PREFS, Context.MODE_PRIVATE)
        val saved = prefs.getString(DEVICE_KEY, null)
        if (!saved.isNullOrBlank()) return saved
        val created = java.util.UUID.randomUUID().toString()
        prefs.edit().putString(DEVICE_KEY, created).apply()
        return created
    }
}
