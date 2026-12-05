package com.dphonor.roadbook.data.diag

import android.content.Context
import java.io.File

/**
 * 诊断包 Android 侧执行层（ROADMAP E4）。
 *
 * - 导出目录：app 外部缓存 `diag/`（不进用户可见目录，随系统清理）。
 * - 导出文件：`diag-<createdAt>-<seq>.json`，文件名带创建时刻供 7 天清理判断。
 * - 清理：`cleanupExpired(now)` 启动时调用，删除过期文件（解析失败的文件也删）。
 */
class DiagnosticExporter(
    private val context: Context,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    private val appContext: Context = context.applicationContext

    /** 诊断目录：externalCacheDir/diag（不可用时回退 cacheDir/diag，仍属 app 私有目录）。 */
    fun diagDir(): File {
        val base = appContext.getExternalFilesDir(null)?.parentFile
            ?.resolve("cache") ?: appContext.cacheDir
        val dir = base.resolve("diag")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    /** 当前应导出的内容快照（预览页与导出用同一份，避免预览≠落盘）。 */
    fun collect(inputs: DiagInputs): DiagBundle = DiagAssembler.assemble(inputs)

    /** 导出 JSON 到外部缓存目录，返回文件；失败抛 IOException（调用方提示）。 */
    fun exportToFile(bundle: DiagBundle): File {
        val dir = diagDir()
        cleanupExpired(clock())
        val seq = (dir.listFiles()?.size ?: 0) + 1
        val file = File(dir, DiagRetention.fileNameFor(clock(), seq))
        file.writeText(DiagJson.toJson(bundle), Charsets.UTF_8)
        return file
    }

    /** 7 天清理：删除过期（或文件名不可解析）的诊断文件；返回删除数量。 */
    fun cleanupExpired(nowAt: Long = clock()): Int {
        val dir = diagDir()
        if (!dir.exists()) return 0
        var deleted = 0
        dir.listFiles()?.forEach { file ->
            if (file.isFile && DiagRetention.isExpired(file.name, nowAt)) {
                if (file.delete()) deleted++
            }
        }
        return deleted
    }

    companion object {
        /** app 外部缓存诊断目录（供设置页预览文案/SAF 默认文件名）。 */
        fun diagDir(context: Context): File {
            val exporter = DiagnosticExporter(context)
            return exporter.diagDir()
        }
    }
}
