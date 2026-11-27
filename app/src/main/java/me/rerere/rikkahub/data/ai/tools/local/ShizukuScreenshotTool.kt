
package me.rerere.rikkahub.data.ai.tools.local

import android.content.Context
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.shizuku.ShizukuManager
import java.io.File

private const val SHOT_TIMEOUT_MS = 20_000

/**
 * Capture the current display via Shizuku screencap (shell UID — the same level `adb shell`
 * gets). Needs NO accessibility service, and cannot be blocked by the foreground app
 * (unlike the node tree, raw frame-buffer capture is invisible to app-side detection).
 */
fun shizukuScreenshotTool(context: Context): Tool = Tool(
    name = "shizuku_screenshot",
    description = """
        Capture the current display via Shizuku screencap (adb-shell privileges, no
        accessibility service needed) and return it as a visible image attachment.
        Works even when the foreground app blocks accessibility. Call it after gestures
        to visually verify results.
    """.trimIndent().replace("\n", " "),
    parameters = { InputSchema.Obj(properties = buildJsonObject {}) },
    execute = {
        val ts = System.currentTimeMillis()
        val shellPath = "/sdcard/Pictures/RikkaHub/rikkahub-shot-$ts.png"

        // ① 在 Shizuku 的 shell-UID 进程里截屏，同时抓一下前台应用信息
        val run = ShizukuManager.exec(
            context,
            "mkdir -p /sdcard/Pictures/RikkaHub && screencap -p $shellPath && " +
                "dumpsys window | grep mCurrentFocus",
            SHOT_TIMEOUT_MS,
        )
        val exitCode = run["exit_code"]?.jsonPrimitive?.intOrNull
        if (exitCode != 0) {
            return@Tool listOf(
                UIMessagePart.Text(
                    buildJsonObject {
                        put("error", "screencap_failed")
                        put("detail", run.toString())
                        put("recovery", "Open the Shizuku app, make sure its service is running " +
                            "and this app is authorized (Settings -> Shizuku).")
                    }.toString()
                )
            )
        }

        // ② 拷进 app 私有缓存 —— file:// 必须是 app 自己可读的路径
        //    （与 CameraPhotoTool / ScreenshotTool 相同的模式）
        val cacheDir = File(context.cacheDir, "screenshots").apply { mkdirs() }
        val cacheFile = File(cacheDir, "shizuku-shot-$ts.png")
        val copied = runCatching {
            File(shellPath).inputStream().use { input ->
                cacheFile.outputStream().use { input.copyTo(it) }
            }
            cacheFile.length() > 0
        }.getOrDefault(false)
        if (!copied) {
            return@Tool listOf(
                UIMessagePart.Text(
                    buildJsonObject {
                        put("error", "read_failed")
                        put("detail", "screencap wrote to $shellPath but the app could not read it")
                    }.toString()
                )
            )
        }

        // ③ 图片在前、JSON 在后 —— 与 ScreenshotTool 相同的返回顺序
        listOf(
            UIMessagePart.Image(url = "file://${cacheFile.absolutePath}"),
            UIMessagePart.Text(
                buildJsonObject {
                    put("success", true)
                    put("file_path", cacheFile.absolutePath)
                    put("gallery_path", shellPath)
                    put("foreground", run["stdout"]?.jsonPrimitive?.contentOrNull ?: "")
                    put("source", "shizuku_screencap")
                }.toString()
            ),
        )
    }
)
