package com.androidharness.app.skills

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/** The bundled troubleshooting playbooks and the diagnostics script's structured output. */
class TroubleshootingTemplatesTest {
    private val skills = File("src/main/assets/skills")
    private val templates = File(skills, "android-diagnostics/templates")

    @Test fun `troubleshoot is a slash command and every template it names exists`() {
        val parsed = SkillParser.parse(File(skills, "troubleshoot/SKILL.md").readText())
        assertEquals("troubleshoot", parsed.name)
        assertTrue("runs as /troubleshoot <problem>", CommandTemplate.applies(parsed.fields, parsed.body))
        val named = Regex("templates/([a-z-]+\\.md)").findAll(parsed.body).map { it.groupValues[1] }.toSet()
        assertEquals(setOf("storage-full.md", "battery-drain.md", "app-crash.md", "apk-install-failure.md",
            "slow-device.md", "network.md", "report.md"), named)
        named.forEach { assertTrue("$it exists", File(templates, it).isFile) }
    }

    @Test fun `every playbook measures with real topics, keeps fixes behind approval and ends in the report`() {
        val script = File(skills, "android-diagnostics/scripts/diagnose.sh").readText()
        val topics = Regex("TOPICS=\"([^\"]+)\"").find(script)!!.groupValues[1].split(' ').toSet()
        templates.listFiles { f -> f.name.endsWith(".md") && f.name != "report.md" }!!.forEach { file ->
            val text = file.readText()
            val used = Regex("diagnose\\.sh ([a-z-]+)").findAll(text).map { it.groupValues[1] }.toList()
            assertTrue("${file.name} runs the script", used.isNotEmpty())
            used.forEach { assertTrue("${file.name}: unknown topic $it", it in topics) }
            assertTrue("${file.name} has the fix order", "## Fixes (preview, ask, act, verify)" in text)
            assertTrue("${file.name} ends in the shared report", "templates/report.md" in text)
        }
    }

    @Test fun `report template keeps measured, inferred and unchecked apart`() {
        val headings = Regex("^## (.+)$", RegexOption.MULTILINE).findAll(File(templates, "report.md").readText()).map { it.groupValues[1] }.toList()
        assertEquals(listOf("Answer", "Device and access", "Measured", "Inferred", "Not checked", "Recommended actions", "Verification", "Files"), headings)
    }

    @Test fun `diagnostics script writes valid json even with quotes in the package and no Android tools`() {
        val sh = listOf("/bin/sh", "/system/bin/sh").map(::File).firstOrNull { it.canExecute() }
        assumeTrue("needs a POSIX shell", sh != null)
        val dir = Files.createTempDirectory("diag").toFile()
        try {
            val proc = ProcessBuilder(sh!!.path, File(skills, "android-diagnostics/scripts/diagnose.sh").absolutePath, "app-version", "com.ex\"ample\\x")
                .directory(dir).redirectErrorStream(true)
                .also { it.environment()["HARNESS_DIAG_DIR"] = File(dir, "r").path }
                .start()
            val out = proc.inputStream.bufferedReader().readText()
            assertTrue(proc.waitFor(60, TimeUnit.SECONDS))
            assertEquals(out, 0, proc.exitValue())
            val jsonPath = Regex("Structured: (\\S+\\.json)").find(out)?.groupValues?.get(1)
            assertTrue(out, jsonPath != null)
            val root = Json.parseToJsonElement(File(jsonPath!!).readText()).jsonObject
            assertEquals(1, root["schema"]!!.jsonPrimitive.int)
            assertEquals("app-version", root["topic"]!!.jsonPrimitive.content)
            assertEquals("com.ex\"ample\\x", root["package"]!!.jsonPrimitive.content)
            assertTrue(root["privilege"]!!.jsonPrimitive.content in setOf("app", "shell", "root"))
            val sections = root["sections"]!!.jsonArray.map { it.jsonObject["name"]!!.jsonPrimitive.content }
            assertTrue(sections.toString(), sections.any { it.startsWith("package ") })
            assertTrue(root["findings"]!!.jsonArray.isNotEmpty())
            assertTrue(File(root["report"]!!.jsonPrimitive.content).isFile)
        } finally {
            dir.deleteRecursively()
        }
    }
}
