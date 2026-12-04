package com.androidharness.app.local

import android.content.Context
import androidx.work.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.FilterInputStream
import java.util.zip.GZIPInputStream

/** Install the runtime generated for this APK, without depending on another repository. */
class GpuDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        var partial: File? = null
        try {
            val spec = gpuPackage(applicationContext)
            val target = gpuLibrary(applicationContext, spec)
            if (spec.verified(target)) return Result.success()
            target.parentFile!!.mkdirs()
            val staging = File(target.parentFile, "$id.part")
            partial = staging
            applicationContext.assets.open("gpu-runtime/${spec.asset}.pack").use { asset ->
                val input = object : FilterInputStream(asset) {
                    var count = 0L
                    override fun read(): Int = super.read().also { if (it >= 0) count++; check(count <= spec.downloadBytes) }
                    override fun read(b: ByteArray, off: Int, len: Int): Int =
                        `in`.read(b, off, len).also { if (it > 0) count += it; check(count <= spec.downloadBytes) }
                }
                var written = 0L
                var lastProgress = 0L
                GZIPInputStream(input).use { source ->
                    staging.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = source.read(buffer)
                            if (n < 0) break
                            written += n
                            check(written <= spec.bytes) { "GPU package exceeds its expected size." }
                            output.write(buffer, 0, n)
                            if (System.nanoTime() - lastProgress > 250_000_000) {
                                setProgress(workDataOf("downloaded" to input.count))
                                lastProgress = System.nanoTime()
                            }
                        }
                        output.fd.sync()
                    }
                }
                check(written == spec.bytes && input.count == spec.downloadBytes) { "GPU package is incomplete." }
            }
            setProgress(workDataOf("downloaded" to spec.downloadBytes, "installing" to true))
            currentCoroutineContext().ensureActive()
            check(spec.verified(staging)) { "Bundled GPU package verification failed." }
            check(staging.setReadOnly()) { "Could not protect the GPU runtime." }
            check(staging.renameTo(target)) { "Could not install the GPU runtime." }
            return Result.success()
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { return Result.failure(workDataOf("error" to (e.message ?: "GPU installation failed."))) }
        finally { partial?.delete() }
    }
}
