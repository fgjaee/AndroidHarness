package com.androidharness.app.agent

import android.content.Context
import com.androidharness.app.data.update.UpdateInstallPolicy
import java.io.File

/** Stage a workspace copy before asking for approval, then verify the installed bytes. */
internal object DeveloperDevice {
    suspend fun install(
        context: Context, root: File?, plan: DeveloperPlan,
        install: suspend (String, String) -> DevResult,
    ): DevResult {
        if (root == null || plan.pkg == context.packageName) return DevResult(false, "Choose a local project and a separate test package.", true)
        val dir = root.canonicalFile
        val source = File(dir, plan.apk).canonicalFile
        if (!source.toPath().startsWith(dir.toPath()) || !source.isFile || source.length() !in 1..UpdateInstallPolicy.MAX_APK_BYTES)
            return DevResult(false, "Missing or invalid build output: ${plan.apk}", true)
        val staged = File.createTempFile(".developer-", ".apk", dir)
        try {
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            java.security.DigestInputStream(source.inputStream(), digest).use { input ->
                staged.outputStream().use { output -> input.copyTo(output) }
            }
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            @Suppress("DEPRECATION")
            val info = context.packageManager.getPackageArchiveInfo(staged.path, 0)
            if (info?.packageName != plan.pkg) return DevResult(false, "The built APK does not match ${plan.pkg}.", true)
            val user = android.os.Process.myUid() / 100000
            val command = UpdateInstallPolicy.command(staged, user).last()
            val path = "'${staged.absolutePath.replace("'", "'\\''")}'"
            val verify = """
                set -e
                expected=${'$'}(/system/bin/sha256sum $path)
                [ "${'$'}{expected%% *}" = "$hash" ] || exit 30
                $command
                base=${'$'}(/system/bin/pm path --user $user ${plan.pkg} | /system/bin/head -n 1)
                case "${'$'}base" in package:/*) ;; *) exit 31 ;; esac
                actual=${'$'}(/system/bin/sha256sum "${'$'}{base#package:}")
                [ "${'$'}{actual%% *}" = "$hash" ] || exit 32
            """.trimIndent()
            return install(verify, "Install ${plan.pkg} (${info.versionName}) from ${plan.apk} using root and verify its contents?")
        } finally {
            staged.delete()
        }
    }
}
