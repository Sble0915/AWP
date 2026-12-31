package com.awp.mobile.core

import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.zip.ZipInputStream

data class RepackResult(
    val outputFile: File,
    val route: Route,
    val magic: String,
    val entryCount: Int,
    val texConverted: Int,
    val shadersPatched: Int,
    val audioStripped: Int,
    val outputSize: Long,
    val workshopId: String?,
    val title: String?,
)

object SceneRepacker {
    private val STEAM_URL_RE = Regex("""^steam://url/CommunityFilePage/(\d+)$""", RegexOption.IGNORE_CASE)

    fun normalizeProjectJson(
        project: JSONObject,
        workshopId: String?,
        setVolumeZero: Boolean,
    ): JSONObject {
        val copy = JSONObject(project.toString())
        val rawUrl = copy.optString("workshopurl", "")
        if (rawUrl.isNotBlank()) {
            val m = STEAM_URL_RE.matchEntire(rawUrl.trim())
            if (m != null) {
                copy.put(
                    "workshopurl",
                    "https://steamcommunity.com/sharedfiles/filedetails/?id=${m.groupValues[1]}"
                )
            }
        } else if (!workshopId.isNullOrBlank() && workshopId.all(Char::isDigit)) {
            copy.put("workshopurl", "https://steamcommunity.com/sharedfiles/filedetails/?id=$workshopId")
        }

        if (setVolumeZero) {
            val general = copy.optJSONObject("general") ?: JSONObject().also { copy.put("general", it) }
            val props = general.optJSONObject("properties") ?: JSONObject().also { general.put("properties", it) }
            if (!props.has("volume")) {
                props.put("volume", JSONObject().put("value", 0))
            }
        }
        return copy
    }

    fun findExistingOutputFile(outputDir: File, workshopId: String): File? {
        if (workshopId.isBlank()) return null
        val exact = File(outputDir, "$workshopId.mpkg")
        if (exact.exists() && exact.isFile) return exact
        val legacyExact = File(outputDir, "$workshopId.mp4")
        if (legacyExact.exists() && legacyExact.isFile) return legacyExact
        val legacyWsRe = Regex("""^ws_${Regex.escape(workshopId)}_\d+\.(mpkg|mp4)$""")
        return outputDir.listFiles()
            ?.filter { it.isFile && legacyWsRe.matches(it.name) }
            ?.maxByOrNull { it.lastModified() }
    }

    private fun resolveWorkshopId(project: JSONObject, workshopDir: File, workshopIdHint: String?): String? {
        return project.optString("workshopid", "").ifBlank {
            workshopIdHint?.takeIf { it.all(Char::isDigit) }
                ?: workshopDir.name.takeIf { it.all(Char::isDigit) }
                ?: ""
        }.ifBlank { null }
    }

    fun repackVideo(
        workshopDir: File,
        outputMpkg: File,
        workshopIdHint: String? = null,
    ): RepackResult {
        val project = CompatibilityAnalyzer.readProjectJson(workshopDir)
        val wid = resolveWorkshopId(project, workshopDir, workshopIdHint)
        val title = project.optString("title", "").ifBlank { null }

        val relVideo = project.optString("file", "").replace('\\', '/').trimStart('/')
        val videoFile = File(workshopDir, relVideo)
        if (relVideo.isBlank() || !videoFile.exists()) {
            throw IllegalArgumentException("영상 파일($relVideo)을 찾을 수 없습니다.")
        }

        val declaredPreview = project.optString("preview", "").replace('\\', '/').trimStart('/')
        var previewName: String? = null
        var previewFile: File? = null
        if (declaredPreview.isNotBlank()) {
            val candidate = File(workshopDir, declaredPreview)
            if (candidate.exists() && candidate.isFile) {
                previewName = declaredPreview
                previewFile = candidate
            }
        }
        if (previewFile == null) {
            for (fallback in listOf("preview.jpg", "preview.gif", "preview.png")) {
                val candidate = File(workshopDir, fallback)
                if (candidate.exists() && candidate.isFile) {
                    previewName = fallback
                    previewFile = candidate
                    break
                }
            }
        }

        val normProj = normalizeProjectJson(project, wid, setVolumeZero = false)
        normProj.put("file", relVideo)
        if (previewName != null && normProj.optString("preview", "").isBlank()) {
            normProj.put("preview", previewName)
        }

        val sources = ArrayList<PkgEntrySource>(3)
        sources.add(PkgEntrySource.FileSource(relVideo, videoFile))
        if (previewName != null && previewFile != null) {
            sources.add(PkgEntrySource.FileSource(previewName, previewFile))
        }
        sources.add(PkgEntrySource.BytesSource("project.json", normProj.toString(2).toByteArray(Charsets.UTF_8)))

        PkgFormat.writePkgStreaming(outputMpkg, sources, magic = "PKGM0014", sortEntries = true)

        return RepackResult(
            outputFile = outputMpkg,
            route = Route.VIDEO,
            magic = "PKGM0014",
            entryCount = sources.size,
            texConverted = 0,
            shadersPatched = 0,
            audioStripped = 0,
            outputSize = outputMpkg.length(),
            workshopId = wid,
            title = title,
        )
    }

    fun repackScene(
        workshopDir: File,
        outputMpkg: File,
        imageCodec: ImageCodec,
        maxTexSize: Int = 4096,
        texCodec: String = "etc2",
        stripAudio: Boolean = true,
        workshopIdHint: String? = null,
    ): RepackResult {
        val project = CompatibilityAnalyzer.readProjectJson(workshopDir)
        val wid = resolveWorkshopId(project, workshopDir, workshopIdHint)
        val title = project.optString("title", "").ifBlank { null }

        val pkgFile = CompatibilityAnalyzer.findPkgFile(workshopDir)
        val declaredPreview = project.optString("preview", "").replace('\\', '/').trimStart('/')
        val previewFallbacks = setOf("preview.jpg", "preview.gif", "preview.png")

        val stageDir = File(outputMpkg.parentFile ?: workshopDir, ".stage_${System.nanoTime()}").apply { mkdirs() }
        try {
            val sources = LinkedHashMap<String, PkgEntrySource>()
            var fileSeq = 0
            var texConverted = 0
            var shadersPatched = 0
            var audioStripped = 0
            val mobileMagic: String
            val diskThreshold = 32 * 1024

            fun putBytes(name: String, data: ByteArray) {
                val norm = name.replace('\\', '/')
                if (data.size >= diskThreshold) {
                    val tmp = File(stageDir, "e_${fileSeq++}.bin")
                    tmp.writeBytes(data)
                    sources[norm] = PkgEntrySource.FileSource(norm, tmp)
                } else {
                    sources[norm] = PkgEntrySource.BytesSource(norm, data)
                }
            }

            if (pkgFile != null) {
                val archive = PkgFormat.readPkg(pkgFile)
                mobileMagic = PkgFormat.deriveMobileMagic(archive.magic)
                for (entry in archive.entries) {
                    val norm = entry.name.replace('\\', '/')
                    val low = norm.lowercase()

                    if (stripAudio && low.startsWith("sounds/")) {
                        audioStripped++
                        continue
                    }

                    var data = archive.readEntry(entry)
                    if (low.endsWith(".tex")) {
                        data = TexConverter.convertTexForMobile(
                            data = data,
                            imageCodec = imageCodec,
                            maxSize = maxTexSize,
                            texCodec = texCodec,
                        )
                        texConverted++
                    } else if (low.startsWith("shaders/") && (low.endsWith(".frag") || low.endsWith(".vert"))) {
                        val src = String(data, Charsets.UTF_8)
                        val patched = ShaderPatcher.patchShader(src)
                        if (patched != src) shadersPatched++
                        data = patched.toByteArray(Charsets.UTF_8)
                    }
                    putBytes(norm, data)
                }
            } else {
                val looseScene = File(workshopDir, "scene.json")
                if (!looseScene.exists()) {
                    throw IllegalArgumentException("No .pkg archive or scene.json found in ${workshopDir.name}")
                }
                mobileMagic = "PKGM0020"
                for (file in workshopDir.walkTopDown().filter { it.isFile }) {
                    val norm = file.relativeTo(workshopDir).path.replace('\\', '/')
                    val low = norm.lowercase()
                    if (low == "project.json" ||
                        low == declaredPreview.lowercase() ||
                        low in previewFallbacks
                    ) {
                        continue
                    }
                    if (stripAudio && low.startsWith("sounds/")) {
                        audioStripped++
                        continue
                    }

                    if (low.endsWith(".tex")) {
                        val data = TexConverter.convertTexForMobile(
                            data = file.readBytes(),
                            imageCodec = imageCodec,
                            maxSize = maxTexSize,
                            texCodec = texCodec,
                        )
                        texConverted++
                        putBytes(norm, data)
                    } else if (low.startsWith("shaders/") && (low.endsWith(".frag") || low.endsWith(".vert"))) {
                        val src = file.readText(Charsets.UTF_8)
                        val patched = ShaderPatcher.patchShader(src)
                        if (patched != src) shadersPatched++
                        putBytes(norm, patched.toByteArray(Charsets.UTF_8))
                    } else if (file.length() >= diskThreshold) {
                        sources[norm] = PkgEntrySource.FileSource(norm, file)
                    } else {
                        putBytes(norm, file.readBytes())
                    }
                }
            }

            // Merge preview sidecar directly as FileSource
            var previewMerged = false
            if (declaredPreview.isNotBlank()) {
                val pFile = File(workshopDir, declaredPreview)
                if (pFile.exists()) {
                    sources[declaredPreview] = PkgEntrySource.FileSource(declaredPreview, pFile)
                    previewMerged = true
                }
            }
            if (!previewMerged) {
                for (fallback in listOf("preview.jpg", "preview.gif", "preview.png")) {
                    val pFile = File(workshopDir, fallback)
                    if (pFile.exists()) {
                        sources[fallback] = PkgEntrySource.FileSource(fallback, pFile)
                        break
                    }
                }
            }

            val normProj = normalizeProjectJson(project, wid, setVolumeZero = (audioStripped > 0))
            val projBytes = normProj.toString(2).toByteArray(Charsets.UTF_8)
            sources["project.json"] = PkgEntrySource.BytesSource("project.json", projBytes)

            PkgFormat.writePkgStreaming(outputMpkg, sources.values.toList(), magic = mobileMagic, sortEntries = true)

            return RepackResult(
                outputFile = outputMpkg,
                route = Route.SCENE_SIMPLE,
                magic = mobileMagic,
                entryCount = sources.size,
                texConverted = texConverted,
                shadersPatched = shadersPatched,
                audioStripped = audioStripped,
                outputSize = outputMpkg.length(),
                workshopId = wid,
                title = title,
            )
        } finally {
            stageDir.deleteRecursively()
        }
    }

    fun processLocalWorkshop(
        inputDir: File,
        outputDir: File,
        imageCodec: ImageCodec,
        maxTexSize: Int = 4096,
        texCodec: String = "etc2",
        workshopIdHint: String? = null,
    ): Pair<AnalysisResult, RepackResult?> {
        outputDir.mkdirs()
        val rootDir = locateWorkshopRoot(inputDir)
        val analysis = CompatibilityAnalyzer.analyzeWorkshopDir(rootDir)
        val wid = analysis.workshopId
            ?: workshopIdHint?.takeIf { it.all(Char::isDigit) }
            ?: rootDir.name

        return when (analysis.route) {
            Route.VIDEO -> {
                val dst = File(outputDir, "$wid.mpkg")
                val res = repackVideo(workshopDir = rootDir, outputMpkg = dst, workshopIdHint = wid)
                analysis to res
            }

            Route.SCENE_SIMPLE -> {
                val dst = File(outputDir, "$wid.mpkg")
                val res = repackScene(
                    workshopDir = rootDir,
                    outputMpkg = dst,
                    imageCodec = imageCodec,
                    maxTexSize = maxTexSize,
                    texCodec = texCodec,
                    stripAudio = true,
                    workshopIdHint = wid,
                )
                analysis to res
            }

            Route.SCENE_COMPLEX, Route.UNSUPPORTED -> analysis to null
        }
    }

    fun locateWorkshopRoot(baseDir: File): File {
        if (File(baseDir, "project.json").exists()) return baseDir
        baseDir.walkTopDown().maxDepth(3).forEach { file ->
            if (file.isFile && file.name == "project.json") {
                return file.parentFile ?: baseDir
            }
        }
        return baseDir
    }

    fun extractZipToDir(zipStream: InputStream, destDir: File): File {
        destDir.mkdirs()
        val canonicalDest = destDir.canonicalPath
        ZipInputStream(zipStream).use { zis ->
            var entry = zis.nextEntry
            val buffer = ByteArray(8192)
            while (entry != null) {
                val outFile = File(destDir, entry.name)
                if (!outFile.canonicalPath.startsWith(canonicalDest + File.separator) &&
                    outFile.canonicalPath != canonicalDest
                ) {
                    throw SecurityException("Zip slip detected: ${entry.name}")
                }
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    FileOutputStream(outFile).use { fos ->
                        var read = zis.read(buffer)
                        while (read != -1) {
                            fos.write(buffer, 0, read)
                            read = zis.read(buffer)
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return locateWorkshopRoot(destDir)
    }
}
