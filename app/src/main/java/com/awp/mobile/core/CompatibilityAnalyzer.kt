package com.awp.mobile.core

import org.json.JSONObject
import java.io.File

enum class Route {
    VIDEO,
    SCENE_SIMPLE,
    SCENE_COMPLEX,
    UNSUPPORTED,
}

data class AnalysisResult(
    val workshopDir: File,
    val workshopId: String?,
    val title: String?,
    val rawType: String?,
    val route: Route,
    val reasonCode: String,
    val details: String,
    val shaderCount: Int = 0,
    val texCount: Int = 0,
    val audioCount: Int = 0,
)

object CompatibilityAnalyzer {
    private val SUPPORTED_TYPES = setOf("video", "scene")
    private val UNSUPPORTED_TYPES = setOf("web", "application")
    private val BLOCKED_SHADER_PATTERNS = listOf("raymarch", "compute", "tessellation")
    private const val MAX_SHADER_COUNT = 64

    fun readProjectJson(workshopDir: File): JSONObject {
        val raw = File(workshopDir, "project.json").readText(Charsets.UTF_8)
        return JSONObject(raw.removePrefix("\uFEFF"))
    }

    fun findPkgFile(workshopDir: File): File? {
        for (name in listOf("scene.pkg", "gifscene.pkg")) {
            val f = File(workshopDir, name)
            if (f.exists()) return f
        }
        return workshopDir.listFiles()
            ?.filter { it.isFile && it.extension.equals("pkg", ignoreCase = true) }
            ?.minByOrNull { it.name }
    }

    fun analyzeWorkshopDir(workshopDir: File): AnalysisResult {
        val projFile = File(workshopDir, "project.json")
        if (!projFile.exists()) {
            return AnalysisResult(
                workshopDir = workshopDir,
                workshopId = workshopDir.name.takeIf { it.all(Char::isDigit) },
                title = null,
                rawType = null,
                route = Route.UNSUPPORTED,
                reasonCode = "MISSING_PROJECT_JSON",
                details = "project.json 파일을 찾을 수 없습니다.",
            )
        }

        val project = readProjectJson(workshopDir)
        val rawType = project.optString("type", "").ifBlank { null }
        val normType = rawType?.trim()?.lowercase() ?: ""
        val wid = project.optString("workshopid", "").ifBlank {
            workshopDir.name.takeIf { it.all(Char::isDigit) } ?: ""
        }.ifBlank { null }
        val title = project.optString("title", "").ifBlank { null }

        if (normType in UNSUPPORTED_TYPES || normType !in SUPPORTED_TYPES) {
            return AnalysisResult(
                workshopDir = workshopDir,
                workshopId = wid,
                title = title,
                rawType = rawType,
                route = Route.UNSUPPORTED,
                reasonCode = "UNSUPPORTED_TYPE",
                details = "지원하지 않는 배경화면 타입입니다: $rawType",
            )
        }

        if (normType == "video") {
            val rel = project.optString("file", "").replace('\\', '/')
            val videoFile = if (rel.isNotBlank()) File(workshopDir, rel) else null
            if (videoFile == null || !videoFile.exists()) {
                return AnalysisResult(
                    workshopDir = workshopDir,
                    workshopId = wid,
                    title = title,
                    rawType = rawType,
                    route = Route.UNSUPPORTED,
                    reasonCode = "MISSING_VIDEO_FILE",
                    details = "영상 파일($rel)을 찾을 수 없습니다.",
                )
            }
            return AnalysisResult(
                workshopDir = workshopDir,
                workshopId = wid,
                title = title,
                rawType = rawType,
                route = Route.VIDEO,
                reasonCode = "OK",
                details = "Video 파일 추출 가능: $rel",
            )
        }

        val pkgFile = findPkgFile(workshopDir)
        if (pkgFile != null) {
            val archive = PkgFormat.readPkg(pkgFile)
            val entries = archive.entries
            val shaderEntries = entries.filter {
                it.name.replace('\\', '/').lowercase().startsWith("shaders/")
            }
            val texEntries = entries.filter {
                it.name.replace('\\', '/').lowercase().endsWith(".tex")
            }
            val audioEntries = entries.filter {
                it.name.replace('\\', '/').lowercase().startsWith("sounds/")
            }
            return analyzeSceneSources(
                workshopDir = workshopDir,
                wid = wid,
                title = title,
                rawType = rawType,
                shaderItems = shaderEntries.map { it.name to { archive.readEntry(it) } },
                texItems = texEntries.map { it.name to { archive.readEntry(it) } },
                audioCount = audioEntries.size,
                okDetails = "온디바이스 경량 PKGM 변환 가능",
            )
        }

        val looseSceneJson = File(workshopDir, "scene.json")
        if (!looseSceneJson.exists()) {
            return AnalysisResult(
                workshopDir = workshopDir,
                workshopId = wid,
                title = title,
                rawType = rawType,
                route = Route.UNSUPPORTED,
                reasonCode = "MISSING_SCENE_PKG",
                details = "scene.pkg 및 scene.json 파일을 찾을 수 없습니다.",
            )
        }

        val looseFiles = workshopDir.walkTopDown()
            .filter { it.isFile }
            .map { file ->
                val rel = file.relativeTo(workshopDir).path.replace('\\', '/')
                rel to file
            }
            .toList()
        val shaderFiles = looseFiles.filter { it.first.lowercase().startsWith("shaders/") }
        val texFiles = looseFiles.filter { it.first.lowercase().endsWith(".tex") }
        val audioCount = looseFiles.count { it.first.lowercase().startsWith("sounds/") }

        return analyzeSceneSources(
            workshopDir = workshopDir,
            wid = wid,
            title = title,
            rawType = rawType,
            shaderItems = shaderFiles.map { (rel, file) -> rel to { file.readBytes() } },
            texItems = texFiles.map { (rel, file) -> rel to { file.readBytes() } },
            audioCount = audioCount,
            okDetails = "온디바이스 경량 PKGM 변환 가능 (언팩 씬)",
        )
    }

    private fun analyzeSceneSources(
        workshopDir: File,
        wid: String?,
        title: String?,
        rawType: String?,
        shaderItems: List<Pair<String, () -> ByteArray>>,
        texItems: List<Pair<String, () -> ByteArray>>,
        audioCount: Int,
        okDetails: String,
    ): AnalysisResult {
        if (shaderItems.size > MAX_SHADER_COUNT) {
            return AnalysisResult(
                workshopDir = workshopDir,
                workshopId = wid,
                title = title,
                rawType = rawType,
                route = Route.SCENE_COMPLEX,
                reasonCode = "UNSUPPORTED_COMPLEX_SHADER",
                details = "셰이더 개수(${shaderItems.size})가 온디바이스 허용 한도($MAX_SHADER_COUNT)를 초과했습니다.",
                shaderCount = shaderItems.size,
                texCount = texItems.size,
                audioCount = audioCount,
            )
        }

        for ((name, reader) in shaderItems) {
            val src = String(reader(), Charsets.UTF_8).lowercase()
            for (pat in BLOCKED_SHADER_PATTERNS) {
                if (pat in src) {
                    return AnalysisResult(
                        workshopDir = workshopDir,
                        workshopId = wid,
                        title = title,
                        rawType = rawType,
                        route = Route.SCENE_COMPLEX,
                        reasonCode = "UNSUPPORTED_COMPLEX_SHADER",
                        details = "미지원 셰이더 패턴('$pat') 감지: $name",
                        shaderCount = shaderItems.size,
                        texCount = texItems.size,
                        audioCount = audioCount,
                    )
                }
            }
        }

        for ((name, reader) in texItems) {
            val raw = reader()
            val info = try {
                TexConverter.parseTex(raw)
            } catch (e: Exception) {
                return AnalysisResult(
                    workshopDir = workshopDir,
                    workshopId = wid,
                    title = title,
                    rawType = rawType,
                    route = Route.SCENE_COMPLEX,
                    reasonCode = "UNSUPPORTED_TEX_FORMAT",
                    details = "$name: ${e.message}",
                    shaderCount = shaderItems.size,
                    texCount = texItems.size,
                    audioCount = audioCount,
                )
            }
            if (info.freeimageFormat < 0 && info.texFormat !in TexConverter.SUPPORTED_TEX_FORMATS) {
                return AnalysisResult(
                    workshopDir = workshopDir,
                    workshopId = wid,
                    title = title,
                    rawType = rawType,
                    route = Route.SCENE_COMPLEX,
                    reasonCode = "UNSUPPORTED_TEX_FORMAT",
                    details = "$name: 미지원 텍스처 포맷(${info.texFormat})",
                    shaderCount = shaderItems.size,
                    texCount = texItems.size,
                    audioCount = audioCount,
                )
            }
        }

        return AnalysisResult(
            workshopDir = workshopDir,
            workshopId = wid,
            title = title,
            rawType = rawType,
            route = Route.SCENE_SIMPLE,
            reasonCode = "OK",
            details = okDetails,
            shaderCount = shaderItems.size,
            texCount = texItems.size,
            audioCount = audioCount,
        )
    }
}
