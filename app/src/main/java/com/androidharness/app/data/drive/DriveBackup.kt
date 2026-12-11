package com.androidharness.app.data.drive

import android.accounts.Account
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.util.AtomicFile
import androidx.work.*
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit

internal data class DriveAccount(val id: String, val email: String, val wide: Boolean)
internal class DriveProblem(message: String, val retry: Boolean = false) : IOException(message)

/** App-private, non-backed-up journal. Session URLs are capabilities and never appear in tool output. */
internal class DriveStore(context: Context) {
    private val context = context.applicationContext
    private val dir = File(context.noBackupFilesDir, "drive-backups").apply { mkdirs() }
    private fun read(file: File): JSONObject? = synchronized(lock) {
        if (!file.exists() && !File(file.path + ".bak").exists()) null
        else JSONObject(AtomicFile(file).readFully().toString(Charsets.UTF_8))
    }
    private fun write(file: File, json: JSONObject) = synchronized(lock) {
        val atomic = AtomicFile(file)
        val out = atomic.startWrite()
        try { out.write(json.toString().toByteArray(Charsets.UTF_8)); atomic.finishWrite(out) }
        catch (e: Exception) { atomic.failWrite(out); throw e }
    }
    private val accountFile get() = File(dir, "account.json")
    fun account(): DriveAccount? = read(accountFile)?.let {
        DriveAccount(it.getString("id"), it.optString("email"), it.optBoolean("wide"))
    }
    fun connect(account: DriveAccount) = write(accountFile, JSONObject().put("id", account.id)
        .put("email", account.email).put("wide", account.wide))
    fun disconnect() {
        synchronized(lock) { AtomicFile(accountFile).delete() }
        WorkManager.getInstance(context).cancelAllWorkByTag(TAG)
    }
    private fun file(id: String): File {
        require(Regex("[0-9a-f-]{36}").matches(id))
        return File(dir, "job-" + id + ".json")
    }
    fun job(id: String): JSONObject? = read(file(id))
    fun save(job: JSONObject) = write(file(job.getString("id")), job)
    fun jobs(): List<JSONObject> = synchronized(lock) {
        dir.listFiles().orEmpty().filter { it.name.startsWith("job-") && it.name.endsWith(".json") }
            .mapNotNull { read(it) }.sortedByDescending { it.optLong("created") }
    }
    /** Only a real system picker result can create an authorized source. */
    fun select(uri: Uri): String {
        val acct = account() ?: error("Connect Google Drive first")
        require(uri.scheme == "content") { "Choose a document through Android's file picker" }
        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val nameAndSize = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null, null, null)?.use { c ->
            require(c.moveToFirst() && !c.isNull(1)) { "The source has no known size" }
            c.getString(0) to c.getLong(1)
        } ?: error("Cannot read selected file")
        require(nameAndSize.second > 0) { "Empty files are not supported by this backup version" }
        val existing = jobs().firstOrNull {
            it.optString("account") == acct.id && it.optString("uri") == uri.toString() &&
                it.optLong("size") == nameAndSize.second && it.optString("state") !in setOf("Verified", "Failed")
        }
        if (existing != null) return existing.getString("id")
        val id = UUID.randomUUID().toString()
        save(JSONObject().put("id", id).put("account", acct.id).put("uri", uri.toString())
            .put("name", nameAndSize.first).put("size", nameAndSize.second).put("created", System.currentTimeMillis())
            .put("offset", 0L).put("state", "Selected"))
        return id
    }
    fun enqueue(id: String) {
        val j = job(id) ?: error("Select a file in Settings first")
        require(account()?.id == j.optString("account")) { "Connect the original backup account" }
        require(j.optString("state") != "Verified") { "Already verified; use Verify to recheck" }
        val request = OneTimeWorkRequestBuilder<DriveUploadWorker>()
            .setInputData(workDataOf("id" to id))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .addTag(TAG).build()
        WorkManager.getInstance(context).enqueueUniqueWork("drive-" + id, ExistingWorkPolicy.KEEP, request)
    }
    fun pause(id: String) {
        val j = job(id) ?: return
        if (j.optString("state") == "Verified") return
        WorkManager.getInstance(context).cancelUniqueWork("drive-" + id)
    }
    fun summary(j: JSONObject): JSONObject = JSONObject().put("id", j.getString("id"))
        .put("name", j.getString("name")).put("size", j.getLong("size")).put("bytes", j.optLong("offset"))
        .put("state", j.optString("state")).put("remoteId", j.optString("remoteId"))
        .put("md5", j.optString("md5")).put("detail", j.optString("detail"))
    fun accountJobs() = jobs().filter { it.optString("account") == account()?.id }
    companion object { private val lock = Any(); const val TAG = "androidharness-drive" }
}

internal object DriveAuth {
    fun request(wide: Boolean, email: String = ""): AuthorizationRequest {
        val scopes = mutableListOf(Scope("https://www.googleapis.com/auth/drive.file"))
        if (wide) scopes += Scope("https://www.googleapis.com/auth/drive.readonly")
        return AuthorizationRequest.builder().setRequestedScopes(scopes).apply {
            if (email.isNotBlank()) setAccount(Account(email, "com.google"))
        }.build()
    }
    fun complete(context: Context, token: String, wide: Boolean): DriveAccount {
        val about = DriveApi(token).about()
        val user = about.getJSONObject("user")
        val id = user.getString("permissionId")
        require(id.isNotBlank())
        return DriveAccount(id, user.optString("emailAddress"), wide).also { DriveStore(context).connect(it) }
    }
    fun api(context: Context, expected: DriveAccount): DriveApi {
        val auth = Identity.getAuthorizationClient(context.applicationContext)
        fun acquire(): String {
            if (DriveStore(context).account()?.id != expected.id) throw DriveProblem("Google Drive disconnected")
            val result = try { Tasks.await(auth.authorize(request(expected.wide, expected.email)), 45, TimeUnit.SECONDS) }
                catch (_: Exception) { throw DriveProblem("Google authorization needed in Settings") }
            if (result.hasResolution()) throw DriveProblem("Google authorization needed in Settings")
            return result.accessToken ?: throw DriveProblem("Google authorization returned no access token")
        }
        fun check(token: String): String {
            val id = DriveApi(token).about().getJSONObject("user").getString("permissionId")
            if (id != expected.id) throw DriveProblem("Google account changed; reconnect the original account")
            return token
        }
        return DriveApi(check(acquire())) { old ->
            try { Tasks.await(auth.clearToken(ClearTokenRequest.builder().setToken(old).build()), 15, TimeUnit.SECONDS) }
            catch (_: Exception) { throw DriveProblem("Google authorization refresh needed") }
            check(acquire())
        }
    }
}

/** Small fixed-host REST client. No raw response errors, tokens or resumable URLs in logs or model context. */
internal class DriveApi(private var token: String, private val refresh: ((String) -> String)? = null) {
    private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(30, TimeUnit.SECONDS).readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS).callTimeout(180, TimeUnit.SECONDS).build()
    private val base = "https://www.googleapis.com/drive/v3"
    private val json = "application/json; charset=utf-8".toMediaType()
    private val bytes = "application/octet-stream".toMediaType()
    private val fields = "id,name,size,md5Checksum,trashed,parents"
    data class Reply(val code: Int, val range: String?, val location: String?, val body: String)
    private fun call(request: Request, allow404: Boolean = false, allow308: Boolean = false): Reply {
        require(request.url.isHttps && request.url.host in setOf("www.googleapis.com", "upload.googleapis.com"))
        repeat(2) { attempt ->
            val response = try { client.newCall(request.newBuilder().header("Authorization", "Bearer " + token).build()).execute() }
                catch (_: IOException) { throw DriveProblem("Drive network transfer interrupted", true) }
            val reply = response.use { Reply(it.code, it.header("Range"), it.header("Location"),
                if (it.isSuccessful) it.peekBody(512_000).string() else "") }
            if (reply.code == 401 && attempt == 0 && refresh != null) { token = refresh.invoke(token); return@repeat }
            if (reply.code in 200..299 || allow404 && reply.code == 404 || allow308 && reply.code in setOf(308,404,410)) return reply
            throw DriveProblem("Drive HTTP " + reply.code + if (reply.code == 403) " (access or quota)" else "",
                DriveProtocol.retryable(reply.code))
        }
        throw DriveProblem("Google authorization expired")
    }
    private fun get(path: String, query: Map<String,String> = emptyMap(), missing: Boolean = false): JSONObject? {
        val url = (base + path).toHttpUrl().newBuilder().apply { query.forEach { (k,v) -> addQueryParameter(k,v) } }.build()
        val r = call(Request.Builder().url(url).get().build(), allow404 = missing)
        return if (r.code == 404) null else JSONObject(r.body)
    }
    private fun post(path: String, body: JSONObject): JSONObject = JSONObject(call(Request.Builder()
        .url(base + path).post(body.toString().toRequestBody(json)).build()).body)
    fun about(): JSONObject = get("/about", mapOf("fields" to "user(permissionId,emailAddress,displayName),storageQuota"))!!
    fun metadata(id: String): JSONObject? {
        require(Regex("[A-Za-z0-9_-]+").matches(id))
        return get("/files/" + id, mapOf("fields" to fields), true)
    }
    fun list(query: String = "", page: String = ""): JSONObject = get("/files", buildMap {
        put("q", if (query.isBlank()) "trashed=false" else "trashed=false and (" + query + ")")
        put("fields", "nextPageToken,files(" + fields + ")"); put("pageSize", "100")
        if (page.isNotBlank()) put("pageToken", page)
    })!!
    fun id(): String = get("/files/generateIds", mapOf("count" to "1", "space" to "drive"))!!.getJSONArray("ids").getString(0)
    fun folder(): String = synchronized(folderLock) {
        val rows = list("mimeType='application/vnd.google-apps.folder' and appProperties has { key='ahBackupFolder' and value='1' }")
            .getJSONArray("files")
        if (rows.length() > 0) rows.getJSONObject(0).getString("id")
        else post("/files?fields=id", JSONObject().put("name", "AndroidHarness Backups")
            .put("mimeType", "application/vnd.google-apps.folder")
            .put("appProperties", JSONObject().put("ahBackupFolder", "1"))).getString("id")
    }
    fun duplicate(size: Long, md5: String): String? {
        require(Regex("[0-9a-f]{32}").matches(md5))
        var page = ""
        do {
            val result = list("appProperties has { key='ahMd5' and value='" + md5 + "' }", page)
            val rows = result.getJSONArray("files")
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                if (matches(row, size, md5)) {
                    val id = row.getString("id")
                    if (metadata(id)?.let { matches(it, size, md5) } == true) return id
                }
            }
            page = result.optString("nextPageToken")
        } while (page.isNotBlank())
        return null
    }
    fun start(id: String, parent: String, name: String, size: Long, md5: String): String {
        val body = JSONObject().put("id", id).put("name", name).put("parents", JSONArray().put(parent))
            .put("appProperties", JSONObject().put("ahMd5", md5))
        val r = call(Request.Builder().url("https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable&fields=id")
            .header("X-Upload-Content-Type", "application/octet-stream").header("X-Upload-Content-Length", size.toString())
            .post(body.toString().toRequestBody(json)).build())
        val location = r.location ?: throw DriveProblem("Drive returned no upload session", true)
        val url = location.toHttpUrl()
        require(url.isHttps && url.host in setOf("www.googleapis.com", "upload.googleapis.com"))
        return location
    }
    fun probe(session: String, size: Long): Reply = call(Request.Builder().url(session)
        .header("Content-Range", "bytes */" + size).put(ByteArray(0).toRequestBody(bytes)).build(), allow308 = true)
    fun chunk(session: String, offset: Long, data: ByteArray, size: Long): Reply = call(Request.Builder().url(session)
        .header("Content-Range", DriveProtocol.contentRange(offset, data.size, size)).put(data.toRequestBody(bytes)).build(), allow308 = true)
    companion object {
        private val folderLock = Any()
        fun matches(row: JSONObject, size: Long, md5: String) = !row.optBoolean("trashed") &&
            DriveProtocol.verified(size, md5, row.optString("size").toLongOrNull() ?: -1, row.optString("md5Checksum"))
    }
}

internal object DriveSource {
    fun hash(context: Context, uri: Uri, size: Long, check: () -> Unit = {}): String {
        val digest = MessageDigest.getInstance("MD5")
        var read = 0L
        val input = context.contentResolver.openInputStream(uri) ?: throw DriveProblem("Cannot open selected source")
        input.use {
            val buf = ByteArray(1024 * 1024)
            while (true) {
                check()
                val n = it.read(buf)
                if (n < 0) break
                if (n == 0) continue
                read += n
                if (read > size) throw DriveProblem("Selected source size changed")
                digest.update(buf, 0, n)
            }
        }
        if (read != size) throw DriveProblem("Selected source size changed")
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    fun read(context: Context, uri: Uri, offset: Long, length: Int): ByteArray {
        val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: throw DriveProblem("Cannot read selected source")
        android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).use { stream ->
            val channel = stream.channel
            channel.position(offset)
            val data = ByteArray(length)
            val buffer = ByteBuffer.wrap(data)
            while (buffer.hasRemaining()) {
                if (channel.read(buffer) <= 0) throw DriveProblem("Selected source is truncated or not seekable")
            }
            return data
        }
    }
}

/** Remote re-verification always checks both current source and fresh metadata. */
internal suspend fun verifyDriveJob(context: Context, id: String): Boolean = withContext(Dispatchers.IO) {
    val store = DriveStore(context)
    val job = store.job(id) ?: error("Unknown backup")
    val account = store.account() ?: error("Connect Google Drive")
    require(account.id == job.optString("account") && job.optString("state") == "Verified")
    val size = job.getLong("size")
    val md5 = DriveSource.hash(context, Uri.parse(job.getString("uri")), size)
    val remote = DriveAuth.api(context, account).metadata(job.getString("remoteId"))
    val ok = md5 == job.optString("md5") && remote?.let { DriveApi.matches(it, size, md5) } == true
    if (!ok) { job.put("state", "Verification failed"); store.save(job) }
    ok
}
