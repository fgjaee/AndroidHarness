package com.androidharness.app.data.drive

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** One durable, user-selected upload. No local or remote deletion. */
class DriveUploadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val store = DriveStore(context)
    private fun foreground(id: String, offset: Long, size: Long): ForegroundInfo {
        val channel = "drive-backup"
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(channel, "Google Drive backups", NotificationManager.IMPORTANCE_LOW))
        val progress = if (size > 0) (offset.toDouble() * 100 / size).toInt().coerceIn(0,100) else 0
        val notice = Notification.Builder(applicationContext, channel).setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("AndroidHarness Drive backup").setContentText("Uploading or verifying backup")
            .setOnlyAlertOnce(true).setOngoing(true).setProgress(100, progress, size <= 0)
            .addAction(Notification.Action.Builder(null, "Pause", androidx.work.WorkManager.getInstance(applicationContext)
                .createCancelPendingIntent(this.id)).build()).build()
        val notificationId = 0x40000000 or (id.hashCode() and 0x0fffffff)
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(notificationId, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else ForegroundInfo(notificationId, notice)
    }
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val id = inputData.getString("id") ?: return@withContext Result.failure()
        val job = store.job(id) ?: return@withContext Result.failure()
        if (job.optString("state") == "Verified") return@withContext Result.success()
        fun state(value: String, detail: String = "") {
            job.put("state", value).put("detail", detail); store.save(job)
        }
        fun active() {
            if (isStopped) throw CancellationException("Backup paused")
            if (store.account()?.id != job.optString("account")) throw DriveProblem("Connect the original account")
        }
        fun done(remoteId: String, size: Long) {
            job.put("remoteId", remoteId).put("offset", size).remove("session")
            state("Verified", "Remote file size and MD5 matched the selected source")
        }
        try {
            active()
            val account = store.account() ?: throw DriveProblem("Connect Google Drive")
            val size = job.getLong("size")
            val uri = Uri.parse(job.getString("uri"))
            setForeground(foreground(id, job.optLong("offset"), size))
            state("Hashing")
            val md5 = DriveSource.hash(applicationContext, uri, size, ::active)
            val prior = job.optString("md5")
            if (prior.isNotBlank() && prior != md5) throw DriveProblem("Source changed; select it as a new backup")
            job.put("md5", md5); store.save(job)
            active()
            val api = DriveAuth.api(applicationContext, account)
            var remoteId = job.optString("remoteId")
            if (remoteId.isNotBlank()) {
                val remote = api.metadata(remoteId)
                if (remote != null) {
                    if (!DriveApi.matches(remote, size, md5)) throw DriveProblem("Remote copy does not match the source")
                    done(remoteId, size); return@withContext Result.success()
                }
            } else {
                val duplicate = api.duplicate(size, md5)
                if (duplicate != null) {
                    done(duplicate, size); return@withContext Result.success()
                }
                remoteId = api.id()
                job.put("remoteId", remoteId); store.save(job)
            }
            var session = job.optString("session")
            var offset = 0L
            if (session.isNotBlank()) {
                val reply = api.probe(session, size)
                when (reply.code) {
                    200,201 -> offset = size
                    308 -> offset = DriveProtocol.confirmedOffset(reply.range, size)
                    404,410 -> { session = ""; job.remove("session"); store.save(job) }
                }
            }
            if (session.isBlank()) {
                active()
                session = api.start(remoteId, api.folder(), job.getString("name"), size, md5)
                offset = 0L
                job.put("session", session).put("offset", offset); store.save(job)
            }
            state("Uploading")
            while (offset < size) {
                active()
                val data = DriveSource.read(applicationContext, uri, offset, minOf(DriveProtocol.CHUNK.toLong(), size - offset).toInt())
                val reply = api.chunk(session, offset, data, size)
                val next = when (reply.code) {
                    200,201 -> size
                    308 -> DriveProtocol.confirmedOffset(reply.range, size)
                    404,410 -> { job.remove("session"); store.save(job); throw DriveProblem("Upload session expired; restarting", true) }
                    else -> throw DriveProblem("Unexpected upload response")
                }
                if (next <= offset || next > offset + data.size) throw DriveProblem("Upload offset needs recheck", true)
                offset = next
                job.put("offset", offset); store.save(job)
                setForeground(foreground(id, offset, size))
            }
            active()
            state("Verifying")
            val remote = api.metadata(remoteId) ?: throw DriveProblem("Uploaded file is not visible yet", true)
            if (!DriveApi.matches(remote, size, md5)) throw DriveProblem("Remote size or checksum does not match")
            val finalHash = DriveSource.hash(applicationContext, uri, size, ::active)
            if (finalHash != md5) throw DriveProblem("Local source changed during upload")
            done(remoteId, size)
            Result.success()
        } catch (e: CancellationException) {
            state("Paused", "Resume checks the server-confirmed offset"); throw e
        } catch (e: DriveProblem) {
            val retry = e.retry && runAttemptCount < 5
            state(if (retry) "Retry scheduled" else "Paused", e.message ?: "Backup needs attention")
            if (retry) Result.retry() else Result.failure()
        } catch (_: Exception) {
            state("Paused", "Backup could not continue. Check file access and Google authorization.")
            Result.failure()
        }
    }
}
