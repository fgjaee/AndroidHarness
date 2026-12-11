package com.androidharness.app.tools

import android.content.Context
import com.androidharness.app.data.drive.DriveAuth
import com.androidharness.app.data.drive.DriveStore
import com.androidharness.app.data.drive.verifyDriveJob
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import org.json.JSONArray

/** Only user-selected backup jobs can be uploaded, even in Full Access. */
internal object DriveBackupTools {
    fun all(context: Context): List<Tool> = listOf(
        tool(context, "drive_status", "List user-authorized backup jobs and their progress. No paths, credentials or private content.", true),
        tool(context, "drive_list", "List up to 100 permitted Drive file metadata records. Use returned nextPageToken as page for more. Account scope may be limited to app-created files.", true,
            mapOf("page" to Schema.string("Optional nextPageToken"))),
        tool(context, "drive_upload", "Queue or resume an already user-selected local backup by its job ID. Does not delete or read arbitrary local files. Returns immediately; poll drive_status later.", false,
            mapOf("id" to Schema.string("ID from drive_status")), listOf("id")),
        tool(context, "drive_verify", "Re-hash the selected source and independently verify its remote size and checksum. No files are deleted.", true,
            mapOf("id" to Schema.string("Verified job ID from drive_status")), listOf("id")),
    )

    private fun tool(context: Context, toolName: String, desc: String, readOnly: Boolean,
        props: Map<String,JsonObject> = emptyMap(), required: List<String> = emptyList()): Tool = object : Tool {
        override val name = toolName
        override val description = desc
        override val isReadOnly = readOnly
        override val parametersSchema = Schema.obj(props, required)
        override fun isAvailable(ctx: ToolContext): Boolean = runCatching { DriveStore(context).account() != null }.getOrDefault(false)
        override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult = withContext(Dispatchers.IO) {
            try {
                val store = DriveStore(context)
                val account = store.account() ?: return@withContext ToolResult(false, "Connect Google Drive in Settings → Backup & restore.")
                val id = args["id"]?.jsonPrimitive?.contentOrNull.orEmpty()
                when (toolName) {
                    "drive_status" -> ToolResult(true, "Account connected. Scope: " +
                        (if (account.wide) "existing files read-only plus app files" else "app-created files only") +
                        "\n" + JSONArray(store.accountJobs().take(100).map { store.summary(it) }).toString())
                    "drive_list" -> {
                        val api = DriveAuth.api(context, account)
                        val quota = api.about().optJSONObject("storageQuota")
                        val list = api.list(page = args["page"]?.jsonPrimitive?.contentOrNull.orEmpty())
                        ToolResult(true, "Quota: " + quota + "\n" + list.toString().take(24000))
                    }
                    "drive_upload" -> {
                        store.enqueue(id); ToolResult(true, "Backup queued. Use drive_status to check progress later; do not poll continuously.")
                    }
                    "drive_verify" -> {
                        val ok = verifyDriveJob(context, id)
                        ToolResult(ok, if (ok) "Fresh source and remote size/MD5 match. No deletion performed." else "Verification failed. Keep the local backup.")
                    }
                    else -> ToolResult(false, "Unknown backup action")
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { ToolResult(false, "Drive action needs attention. Check account authorization, selected file and transfer status in Settings.") }
        }
    }
}
