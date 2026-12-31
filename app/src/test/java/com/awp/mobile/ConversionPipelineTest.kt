package com.awp.mobile

import com.awp.mobile.core.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream

/**
 * Loads javax.imageio.ImageIO and java.awt.image.BufferedImage via reflection because
 * Android unit-test compileClasspath substitutes android.jar (which omits java.awt/javax.imageio).
 */
private class JvmImageCodec : ImageCodec {
    private val imageIoClass = Class.forName("javax.imageio.ImageIO")
    private val readMethod = imageIoClass.getMethod("read", InputStream::class.java)
    private val bufferedImageClass = Class.forName("java.awt.image.BufferedImage")
    private val getWidth = bufferedImageClass.getMethod("getWidth")
    private val getHeight = bufferedImageClass.getMethod("getHeight")
    private val getRgb = bufferedImageClass.getMethod("getRGB", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)

    private fun bufferedToRgba(bi: Any): RgbaImage {
        val w = getWidth.invoke(bi) as Int
        val h = getHeight.invoke(bi) as Int
        val rgba = ByteArray(w * h * 4)
        var p = 0
        for (y in 0 until h) {
            for (x in 0 until w) {
                val argb = getRgb.invoke(bi, x, y) as Int
                rgba[p++] = ((argb ushr 16) and 0xFF).toByte()
                rgba[p++] = ((argb ushr 8) and 0xFF).toByte()
                rgba[p++] = (argb and 0xFF).toByte()
                rgba[p++] = ((argb ushr 24) and 0xFF).toByte()
            }
        }
        return RgbaImage(w, h, rgba)
    }

    override fun decode(encoded: ByteArray): RgbaImage {
        val bi = readMethod.invoke(null, ByteArrayInputStream(encoded))
            ?: throw IllegalArgumentException("ImageIO failed to decode bytes (${encoded.size})")
        return bufferedToRgba(bi)
    }

    override fun resize(image: RgbaImage, newWidth: Int, newHeight: Int): RgbaImage {
        // Nearest-neighbor resize is sufficient for JVM unit test verification.
        val out = ByteArray(newWidth * newHeight * 4)
        for (y in 0 until newHeight) {
            val sy = (y * image.height) / newHeight
            for (x in 0 until newWidth) {
                val sx = (x * image.width) / newWidth
                val srcOff = (sy * image.width + sx) * 4
                val dstOff = (y * newWidth + x) * 4
                System.arraycopy(image.pixels, srcOff, out, dstOff, 4)
            }
        }
        return RgbaImage(newWidth, newHeight, out)
    }
}

class ConversionPipelineTest {
    private val codec = JvmImageCodec()

    private fun buildSyntheticTexRgba(width: Int, height: Int): ByteArray {
        val pixels = ByteArray(width * height * 4) { i -> ((i * 17 + 31) and 0xFF).toByte() }
        val lz4 = net.jpountz.lz4.LZ4Factory.safeInstance().fastCompressor().compress(pixels)
        val out = java.io.ByteArrayOutputStream()
        fun wi32(v: Int) {
            out.write(v and 0xFF); out.write((v ushr 8) and 0xFF)
            out.write((v ushr 16) and 0xFF); out.write((v ushr 24) and 0xFF)
        }
        out.write("TEXV0005".toByteArray(Charsets.US_ASCII)); out.write(0)
        out.write("TEXI0001".toByteArray(Charsets.US_ASCII)); out.write(0)
        wi32(0); wi32(0x2); wi32(width); wi32(height); wi32(width); wi32(height); wi32(-1)
        out.write("TEXB0004".toByteArray(Charsets.US_ASCII)); out.write(0)
        wi32(1); wi32(-1); wi32(0); wi32(1)
        wi32(width); wi32(height); wi32(1); wi32(pixels.size); wi32(lz4.size)
        out.write(lz4)
        return out.toByteArray()
    }

    private fun buildSyntheticTexBc3(width: Int, height: Int): ByteArray {
        val blockCount = ((width + 3) / 4) * ((height + 3) / 4)
        val payload = ByteArray(blockCount * 16) { i -> ((i * 13 + 5) and 0xFF).toByte() }
        val out = java.io.ByteArrayOutputStream()
        fun wi32(v: Int) {
            out.write(v and 0xFF); out.write((v ushr 8) and 0xFF)
            out.write((v ushr 16) and 0xFF); out.write((v ushr 24) and 0xFF)
        }
        out.write("TEXV0005".toByteArray(Charsets.US_ASCII)); out.write(0)
        out.write("TEXI0001".toByteArray(Charsets.US_ASCII)); out.write(0)
        wi32(4); wi32(0x2); wi32(width); wi32(height); wi32(width); wi32(height); wi32(-1)
        out.write("TEXB0004".toByteArray(Charsets.US_ASCII)); out.write(0)
        wi32(1); wi32(-1); wi32(0); wi32(1)
        wi32(width); wi32(height); wi32(0); wi32(payload.size); wi32(payload.size)
        out.write(payload)
        return out.toByteArray()
    }

    @Test
    fun testSyntheticEndToEndSceneRepackRgbaAndEtc2() {
        val parentTmp = File.createTempFile("awp_e2e_", "").apply { delete(); mkdirs() }
        val wsDir = File(parentTmp, "1000000001").apply { mkdirs() }
        try {
            File(wsDir, "preview.jpg").writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()))
            File(wsDir, "project.json").writeText(
                JSONObject()
                    .put("title", "Synthetic Ocean")
                    .put("type", "scene")
                    .put("workshopid", "1000000001")
                    .put("workshopurl", "steam://url/CommunityFilePage/1000000001")
                    .put("preview", "preview.jpg")
                    .toString(2)
            )
            PkgFormat.writePkg(
                File(wsDir, "scene.pkg"),
                mapOf(
                    "scene.json" to """{"objects":[]}""".toByteArray(Charsets.UTF_8),
                    "materials/bg.tex" to buildSyntheticTexRgba(288, 288),
                    "materials/overlay_bc3.tex" to buildSyntheticTexBc3(8, 8),
                    "shaders/effect.frag" to """
                        void main() {
                            const int sampleCount = 4;
                            vec4 sample = texSample2D(g_Texture0, uv);
                            gl_FragColor = sample;
                        }
                    """.trimIndent().toByteArray(Charsets.UTF_8),
                    "sounds/bgm.mp3" to byteArrayOf(0x49, 0x44, 0x33, 0x03),
                ),
                magic = "PKGV0023",
            )

            val analysis = CompatibilityAnalyzer.analyzeWorkshopDir(wsDir)
            assertEquals(Route.SCENE_SIMPLE, analysis.route)

            // ETC2 mode
            val outEtc2 = File(parentTmp, "1000000001_etc2.mpkg")
            val resEtc2 = SceneRepacker.repackScene(
                workshopDir = wsDir,
                outputMpkg = outEtc2,
                imageCodec = codec,
                maxTexSize = 4096,
                texCodec = "etc2",
            )
            assertEquals("PKGM0019", resEtc2.magic)
            assertEquals(1, resEtc2.audioStripped)
            assertEquals(1, resEtc2.shadersPatched)
            assertEquals(2, resEtc2.texConverted)

            val arcEtc2 = PkgFormat.readPkg(outEtc2)
            val names = arcEtc2.entries.map { it.name }
            assertEquals(names.sorted(), names)
            assertFalse(names.any { it.lowercase().startsWith("sounds/") })

            val proj = JSONObject(String(arcEtc2.readEntry(arcEtc2.findEntry("project.json")!!), Charsets.UTF_8))
            assertEquals("https://steamcommunity.com/sharedfiles/filedetails/?id=1000000001", proj.getString("workshopurl"))
            assertEquals(0, proj.getJSONObject("general").getJSONObject("properties").getJSONObject("volume").getInt("value"))

            val bgEtc2 = TexConverter.parseTex(arcEtc2.readEntry(arcEtc2.findEntry("materials/bg.tex")!!))
            assertEquals(5, bgEtc2.texFormat)
            assertEquals(1, bgEtc2.mipmapCount)
            assertEquals(-1, bgEtc2.freeimageFormat)
            assertEquals(0, bgEtc2.isVideoMp4)
            assertEquals(0, bgEtc2.textureWidth % 4)
            assertEquals(0, bgEtc2.textureHeight % 4)
            val decomp = TexConverter.decompressLz4Block(bgEtc2.mip0Payload, bgEtc2.mip0UncompSize)
            assertEquals(bgEtc2.textureWidth * bgEtc2.textureHeight, decomp.size)

            val bc3Etc2 = TexConverter.parseTex(arcEtc2.readEntry(arcEtc2.findEntry("materials/overlay_bc3.tex")!!))
            assertEquals(5, bc3Etc2.texFormat)

            // RGBA mode
            val outRgba = File(parentTmp, "1000000001_rgba.mpkg")
            val resRgba = SceneRepacker.repackScene(
                workshopDir = wsDir,
                outputMpkg = outRgba,
                imageCodec = codec,
                maxTexSize = 4096,
                texCodec = "rgba",
            )
            assertEquals("PKGM0019", resRgba.magic)
            val arcRgba = PkgFormat.readPkg(outRgba)
            val bgRgba = TexConverter.parseTex(arcRgba.readEntry(arcRgba.findEntry("materials/bg.tex")!!))
            assertEquals(0, bgRgba.texFormat)
            val bc3Rgba = TexConverter.parseTex(arcRgba.readEntry(arcRgba.findEntry("materials/overlay_bc3.tex")!!))
            assertEquals(0, bc3Rgba.texFormat)
        } finally {
            parentTmp.deleteRecursively()
        }
    }

    @Test
    fun testShaderPatcherPreservesCommentsAndPatchesCode() {
        val src = """
            // sample stays sample 0
            #define FOO 1
            const int sampleCount = 30;
            for (int i = 0; i < sampleCount; ++i) {
                vec4 sample = texSample2D(g_Texture0, uv);
                float mask = 1;
                vec2 s = rotateVec2(vec2(0, 1), g_Dir);
                vec3 n = sample.xyz * 2 - 1;
                const float k = 0.1 * (30 / 50.0);
                v_TexCoord.z = 0;
            }
        """.trimIndent()
        val out = ShaderPatcher.patchShader(src)
        assertTrue(out.contains("// sample stays sample 0"))
        assertTrue(out.contains("#define FOO 1"))
        assertTrue(out.contains("const float sampleCount = 30.0;"))
        assertTrue(out.contains("for (float i = 0.0; i < sampleCount; ++i)"))
        assertTrue(out.contains("vec4 _sample = texSample2D(g_Texture0, uv);"))
        assertTrue(out.contains("float mask = 1.0;"))
        assertTrue(out.contains("vec2(0.0, 1.0)"))
        assertTrue(out.contains("_sample.xyz * 2.0 - 1.0"))
        assertTrue(out.contains("30.0 / 50.0"))
        assertTrue(out.contains("v_TexCoord.z = 0.0;"))
    }

    @Test
    fun testComplexAndUnsupportedDetection() {
        val tmpRoot = File.createTempFile("awp_test", "").apply { delete(); mkdirs() }
        try {
            val cx = File(tmpRoot, "111")
            cx.mkdirs()
            File(cx, "project.json").writeText("""{"title":"Ray","type":"scene"}""")
            PkgFormat.writePkg(
                File(cx, "scene.pkg"),
                mapOf(
                    "scene.json" to "{}".toByteArray(),
                    "shaders/x.frag" to "void main(){ float raymarch = 1.0; }".toByteArray(),
                ),
                magic = "PKGV0023",
            )
            val rCx = CompatibilityAnalyzer.analyzeWorkshopDir(cx)
            assertEquals(Route.SCENE_COMPLEX, rCx.route)
            assertEquals("UNSUPPORTED_COMPLEX_SHADER", rCx.reasonCode)

            val web = File(tmpRoot, "222")
            web.mkdirs()
            File(web, "project.json").writeText("""{"title":"Web","type":"Web"}""")
            val rWeb = CompatibilityAnalyzer.analyzeWorkshopDir(web)
            assertEquals(Route.UNSUPPORTED, rWeb.route)
            assertEquals("UNSUPPORTED_TYPE", rWeb.reasonCode)
        } finally {
            tmpRoot.deleteRecursively()
        }
    }

    @Test
    fun testEtc2OpaqueAndTransparentBlocks() {
        val red = ByteArray(4 * 4 * 4)
        for (i in 0 until 16) {
            red[i * 4] = 255.toByte()
            red[i * 4 + 3] = 255.toByte()
        }
        val encRed = Etc2Encoder.encodeEtc2Rgba(red, 4, 4)
        assertEquals(16, encRed.size)
        assertEquals(0xFF, encRed[0].toInt() and 0xFF)
        for (k in 1 until 8) assertEquals(0, encRed[k].toInt() and 0xFF)

        val clear = ByteArray(4 * 4 * 4)
        val encClear = Etc2Encoder.encodeEtc2Rgba(clear, 4, 4)
        assertEquals(16, encClear.size)
        for (k in 0 until 8) assertEquals(0, encClear[k].toInt() and 0xFF)
    }

    @Test
    fun testTexsSpritesheetPreservationAndScaling() {
        val out = java.io.ByteArrayOutputStream()
        fun writeI32(v: Int) {
            out.write(v and 0xFF)
            out.write((v ushr 8) and 0xFF)
            out.write((v ushr 16) and 0xFF)
            out.write((v ushr 24) and 0xFF)
        }

        // Build synthetic 516x516 RGBA8888 spritesheet with TEXS0003 trailer (16 frames of 129x129)
        val w = 516
        val h = 516
        val pixels = ByteArray(w * h * 4) { (it and 0xFF).toByte() }
        val lz4Payload = net.jpountz.lz4.LZ4Factory.safeInstance().fastCompressor().compress(pixels)

        val tailBuf = java.nio.ByteBuffer.allocate(9 + 4 + 8 + 16 * 32).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        tailBuf.put("TEXS0003".toByteArray(Charsets.US_ASCII))
        tailBuf.put(0)
        tailBuf.putInt(16)
        tailBuf.putInt(129) // gifWidth
        tailBuf.putInt(129) // gifHeight
        for (i in 0 until 16) {
            val col = i % 4
            val row = i / 4
            tailBuf.putInt(0) // imageId
            tailBuf.putFloat(0.0625f) // frametime
            tailBuf.putFloat((col * 129).toFloat()) // x
            tailBuf.putFloat((row * 129).toFloat()) // y
            tailBuf.putFloat(129f) // w
            tailBuf.putFloat(0f) // u1
            tailBuf.putFloat(0f) // u2
            tailBuf.putFloat(129f) // h
        }
        val origTail = tailBuf.array()

        out.write("TEXV0005".toByteArray(Charsets.US_ASCII)); out.write(0)
        out.write("TEXI0001".toByteArray(Charsets.US_ASCII)); out.write(0)
        writeI32(0); writeI32(0x6); writeI32(w); writeI32(h); writeI32(w); writeI32(h); writeI32(-1)
        out.write("TEXB0004".toByteArray(Charsets.US_ASCII)); out.write(0)
        writeI32(1); writeI32(-1); writeI32(0); writeI32(1)
        writeI32(w); writeI32(h); writeI32(1); writeI32(pixels.size); writeI32(lz4Payload.size)
        out.write(lz4Payload)
        out.write(origTail)
        val synthTex = out.toByteArray()

        // 1. Unresized ETC2 mode -> MUST preserve RGBA8888 (fmt=0), flags=0x6, and verbatim TEXS0003
        val convFull = TexConverter.convertTexForMobile(synthTex, codec, maxSize = 4096, texCodec = "etc2")
        val infoFull = TexConverter.parseTex(convFull)
        assertEquals(0, infoFull.texFormat)
        assertEquals(0x6, infoFull.flags)
        assertEquals(516, infoFull.imageWidth)
        assertEquals(516, infoFull.imageHeight)
        assertEquals(516, infoFull.mip0Width)
        assertEquals(516, infoFull.mip0Height)
        assertArrayEquals(origTail, infoFull.tailBytes)

        // 2. 1/2 downscale -> MUST keep TEXI 516x516, mip0 258x258, gifW/H 129x129, frame coords scaled to 64.5
        val convHalf = TexConverter.convertTexForMobile(synthTex, codec, maxSize = 258, texCodec = "etc2")
        val infoHalf = TexConverter.parseTex(convHalf)
        assertEquals(0, infoHalf.texFormat)
        assertEquals(516, infoHalf.imageWidth)
        assertEquals(516, infoHalf.imageHeight)
        assertEquals(258, infoHalf.mip0Width)
        assertEquals(258, infoHalf.mip0Height)
        assertEquals(origTail.size, infoHalf.tailBytes.size)
        val halfTail = java.nio.ByteBuffer.wrap(infoHalf.tailBytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        assertEquals(129, halfTail.getInt(13)) // gifWidth preserved
        assertEquals(129, halfTail.getInt(17)) // gifHeight preserved
        assertEquals(64.5f, halfTail.getFloat(21 + 16), 0.01f) // frame[0].w
        assertEquals(64.5f, halfTail.getFloat(21 + 32 + 8), 0.01f) // frame[1].x

        // 3. Regular non-spritesheet 400x200 downscaled with maxSize=200, etc2 -> keeps TEXI 400x200, mip0 200x100
        val regOut = java.io.ByteArrayOutputStream()
        val rw = 400
        val rh = 200
        val rPixels = ByteArray(rw * rh * 4) { 127.toByte() }
        val rLz4 = net.jpountz.lz4.LZ4Factory.safeInstance().fastCompressor().compress(rPixels)
        regOut.write("TEXV0005".toByteArray(Charsets.US_ASCII)); regOut.write(0)
        regOut.write("TEXI0001".toByteArray(Charsets.US_ASCII)); regOut.write(0)
        fun writeRegI32(v: Int) {
            regOut.write(v and 0xFF); regOut.write((v ushr 8) and 0xFF)
            regOut.write((v ushr 16) and 0xFF); regOut.write((v ushr 24) and 0xFF)
        }
        writeRegI32(0); writeRegI32(0x2); writeRegI32(rw); writeRegI32(rh); writeRegI32(rw); writeRegI32(rh); writeRegI32(-1)
        regOut.write("TEXB0004".toByteArray(Charsets.US_ASCII)); regOut.write(0)
        writeRegI32(1); writeRegI32(-1); writeRegI32(0); writeRegI32(1)
        writeRegI32(rw); writeRegI32(rh); writeRegI32(1); writeRegI32(rPixels.size); writeRegI32(rLz4.size)
        regOut.write(rLz4)
        val regConv = TexConverter.convertTexForMobile(regOut.toByteArray(), codec, maxSize = 200, texCodec = "etc2")
        val regInfo = TexConverter.parseTex(regConv)
        assertEquals(5, regInfo.texFormat)
        assertEquals(400, regInfo.imageWidth)
        assertEquals(200, regInfo.imageHeight)
        assertEquals(200, regInfo.mip0Width)
        assertEquals(100, regInfo.mip0Height)
        assertEquals(400, regInfo.textureWidth)
        assertEquals(200, regInfo.textureHeight)
    }

    @Test
    fun testVideoRepackToMpkgPkgm0014() {
        val wsDir = File.createTempFile("awp_vid_ws_", "").apply { delete(); mkdirs() }
        val outDir = File.createTempFile("awp_vid_out_", "").apply { delete(); mkdirs() }
        try {
            val videoBytes = ByteArray(150_000) { i -> ((i * 19 + 7) and 0xFF).toByte() }
            val previewBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3, 4)
            File(wsDir, "sample video.mp4").writeBytes(videoBytes)
            File(wsDir, "preview.jpg").writeBytes(previewBytes)
            File(wsDir, "project.json").writeText(
                JSONObject()
                    .put("type", "video")
                    .put("file", "sample video.mp4")
                    .put("preview", "preview.jpg")
                    .put("title", "sample")
                    .put("workshopid", "1000000002")
                    .put("workshopurl", "steam://url/CommunityFilePage/1000000002")
                    .toString(2)
            )

            val (analysis, result) = SceneRepacker.processLocalWorkshop(
                inputDir = wsDir,
                outputDir = outDir,
                imageCodec = codec,
            )
            assertEquals(Route.VIDEO, analysis.route)
            assertNotNull(result)
            assertEquals("1000000002.mpkg", result!!.outputFile.name)
            assertEquals("PKGM0014", result.magic)
            assertEquals(3, result.entryCount)

            val arc = PkgFormat.readPkg(result.outputFile)
            assertEquals("PKGM0014", arc.magic)
            assertEquals(listOf("preview.jpg", "project.json", "sample video.mp4"), arc.entries.map { it.name })
            assertArrayEquals(videoBytes, arc.readEntry(arc.findEntry("sample video.mp4")!!))
            assertArrayEquals(previewBytes, arc.readEntry(arc.findEntry("preview.jpg")!!))
            val proj = JSONObject(String(arc.readEntry(arc.findEntry("project.json")!!), Charsets.UTF_8))
            assertEquals("video", proj.getString("type"))
            assertEquals("sample video.mp4", proj.getString("file"))
            assertEquals("https://steamcommunity.com/sharedfiles/filedetails/?id=1000000002", proj.getString("workshopurl"))
        } finally {
            wsDir.deleteRecursively()
            outDir.deleteRecursively()
        }
    }

    @Test
    fun testUnpackedSceneAndMultiMipMaskConversion() {
        val wsDir = File.createTempFile("awp_unpacked_ws_", "").apply { delete(); mkdirs() }
        val outDir = File.createTempFile("awp_unpacked_out_", "").apply { delete(); mkdirs() }
        try {
            File(wsDir, "project.json").writeText(
                JSONObject()
                    .put("type", "scene")
                    .put("file", "scene.json")
                    .put("preview", "preview.jpg")
                    .put("title", "Unpacked Test")
                    .put("workshopid", "1000000003")
                    .toString(2)
            )
            File(wsDir, "scene.json").writeText("""{"objects":[]}""")
            File(wsDir, "preview.jpg").writeBytes(byteArrayOf(1, 2, 3, 4))
            File(wsDir, "shaders").mkdirs()
            File(wsDir, "shaders/test.frag").writeText("void main() { gl_FragColor = vec4(1.0); }")
            File(wsDir, "sounds").mkdirs()
            File(wsDir, "sounds/bgm.mp3").writeBytes(byteArrayOf(0x49, 0x44, 0x33))
            File(wsDir, "materials").mkdirs()

            // Synthetic 2-mipmap RG88 (fmt=8) mask texture (8x8 mip0 + 4x4 mip1)
            val maskOut = java.io.ByteArrayOutputStream()
            fun wi32(v: Int) {
                maskOut.write(v and 0xFF); maskOut.write((v ushr 8) and 0xFF)
                maskOut.write((v ushr 16) and 0xFF); maskOut.write((v ushr 24) and 0xFF)
            }
            maskOut.write("TEXV0005".toByteArray(Charsets.US_ASCII)); maskOut.write(0)
            maskOut.write("TEXI0001".toByteArray(Charsets.US_ASCII)); maskOut.write(0)
            wi32(8); wi32(0x2); wi32(8); wi32(8); wi32(8); wi32(8); wi32(-1)
            maskOut.write("TEXB0004".toByteArray(Charsets.US_ASCII)); maskOut.write(0)
            wi32(1); wi32(-1); wi32(0); wi32(2) // imageCount=1, freeimg=-1, isVideo=0, mipCount=2
            val mip0 = ByteArray(8 * 8 * 2) { it.toByte() }
            val mip1 = ByteArray(4 * 4 * 2) { (it * 2).toByte() }
            wi32(8); wi32(8); wi32(0); wi32(mip0.size); wi32(mip0.size); maskOut.write(mip0)
            wi32(4); wi32(4); wi32(0); wi32(mip1.size); wi32(mip1.size); maskOut.write(mip1)
            File(wsDir, "materials/mask.tex").writeBytes(maskOut.toByteArray())

            val (analysis, result) = SceneRepacker.processLocalWorkshop(
                inputDir = wsDir,
                outputDir = outDir,
                imageCodec = codec,
                maxTexSize = 2048,
                texCodec = "etc2",
            )
            assertEquals(Route.SCENE_SIMPLE, analysis.route)
            assertNotNull(result)
            assertEquals("PKGM0020", result!!.magic)
            assertEquals(1, result.audioStripped)
            assertEquals(1, result.texConverted)

            val arc = PkgFormat.readPkg(result.outputFile)
            assertNull(arc.findEntry("sounds/bgm.mp3"))
            assertNotNull(arc.findEntry("scene.json"))
            assertNotNull(arc.findEntry("preview.jpg"))
            val maskEntry = arc.findEntry("materials/mask.tex")
            assertNotNull(maskEntry)
            val parsedMask = TexConverter.parseTex(arc.readEntry(maskEntry!!))
            assertEquals(8, parsedMask.texFormat)
            assertEquals(1, parsedMask.mipmapCount)
        } finally {
            wsDir.deleteRecursively()
            outDir.deleteRecursively()
        }
    }

    @Test
    fun testWorkshopIdHintAndDuplicateDetection() {
        val parentTmp = File.createTempFile("awp_hint_parent_", "").apply { delete(); mkdirs() }
        val wsDir = File(parentTmp, "ws_1000000004_1700000000000").apply { mkdirs() }
        val outDir = File(parentTmp, "out").apply { mkdirs() }
        try {
            File(wsDir, "clip.mp4").writeBytes(byteArrayOf(0, 0, 0, 0x18, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte()))
            File(wsDir, "preview.jpg").writeBytes(byteArrayOf(1, 2, 3, 4))
            // project.json intentionally omits "workshopid" (common in Video wallpapers)
            File(wsDir, "project.json").writeText(
                JSONObject()
                    .put("type", "video")
                    .put("file", "clip.mp4")
                    .put("preview", "preview.jpg")
                    .put("title", "No Workshop ID Field")
                    .toString(2)
            )

            val (analysis, result) = SceneRepacker.processLocalWorkshop(
                inputDir = wsDir,
                outputDir = outDir,
                imageCodec = codec,
                workshopIdHint = "1000000004",
            )
            assertEquals(Route.VIDEO, analysis.route)
            assertNotNull(result)
            assertEquals("1000000004.mpkg", result!!.outputFile.name)

            val foundExact = SceneRepacker.findExistingOutputFile(outDir, "1000000004")
            assertNotNull(foundExact)
            assertEquals("1000000004.mpkg", foundExact!!.name)

            val legacyWsFile = File(outDir, "ws_999999_1700000000000.mpkg").apply { writeBytes(byteArrayOf(1, 2)) }
            val foundLegacy = SceneRepacker.findExistingOutputFile(outDir, "999999")
            assertNotNull(foundLegacy)
            assertEquals(legacyWsFile.name, foundLegacy!!.name)
            assertNull(SceneRepacker.findExistingOutputFile(outDir, "111111"))
        } finally {
            parentTmp.deleteRecursively()
        }
    }

    @Test
    fun testStreamingRepackWithLargeEntries() {
        val parentTmp = File.createTempFile("awp_stage_parent_", "").apply { delete(); mkdirs() }
        val wsDir = File(parentTmp, "ws_99887766").apply { mkdirs() }
        val outDir = File(parentTmp, "out").apply { mkdirs() }
        try {
            File(wsDir, "project.json").writeText(
                JSONObject()
                    .put("type", "scene")
                    .put("file", "scene.json")
                    .put("preview", "preview.jpg")
                    .put("title", "Large Scene Test")
                    .put("workshopid", "99887766")
                    .toString(2)
            )
            // > 32 KB entries to force disk-staging FileSource path inside repackScene
            val bigSceneJson = ("{\"objects\":[\"" + "A".repeat(48_000) + "\"]}").toByteArray(Charsets.UTF_8)
            val bigPreview = ByteArray(40_000) { (it and 0xFF).toByte() }
            val bigMdl = ByteArray(64_000) { ((it * 7) and 0xFF).toByte() }
            File(wsDir, "scene.json").writeBytes(bigSceneJson)
            File(wsDir, "preview.jpg").writeBytes(bigPreview)
            File(wsDir, "models").mkdirs()
            File(wsDir, "models/big.mdl").writeBytes(bigMdl)

            val outMpkg = File(outDir, "99887766.mpkg")
            val res = SceneRepacker.repackScene(
                workshopDir = wsDir,
                outputMpkg = outMpkg,
                imageCodec = codec,
                maxTexSize = 2048,
                texCodec = "etc2",
            )
            assertEquals("PKGM0020", res.magic)
            assertEquals(4, res.entryCount)

            val arc = PkgFormat.readPkg(outMpkg)
            assertArrayEquals(bigSceneJson, arc.readEntry(arc.findEntry("scene.json")!!))
            assertArrayEquals(bigPreview, arc.readEntry(arc.findEntry("preview.jpg")!!))
            assertArrayEquals(bigMdl, arc.readEntry(arc.findEntry("models/big.mdl")!!))

            val leftoverStages = outDir.listFiles()?.filter { it.name.startsWith(".stage_") } ?: emptyList()
            assertTrue("Expected no leftover .stage_* dirs, found $leftoverStages", leftoverStages.isEmpty())
        } finally {
            parentTmp.deleteRecursively()
        }
    }

    @Test
    fun testBc7DecoderAndTexConversion() {
        // Build a valid BC7 Mode 6 block (128 bits, little-endian):
        // mode=0b1000000 (7b), R0=127, R1=0, G0=0, G1=127, B0=64, B1=64, A0=127, A1=127 (each 7b),
        // p0=1, p1=1 (each 1b), idx0=0 (3b anchor), idx1=15 (4b), idx2..15=0 (4b each).
        val block = ByteArray(16)
        var bitPos = 0
        fun putBits(value: Int, count: Int) {
            for (i in 0 until count) {
                if ((value ushr i) and 1 == 1) {
                    block[bitPos / 8] = (block[bitPos / 8].toInt() or (1 shl (bitPos % 8))).toByte()
                }
                bitPos++
            }
        }
        putBits(0x40, 7)  // mode 6
        putBits(127, 7); putBits(0, 7)   // R0, R1
        putBits(0, 7); putBits(127, 7)   // G0, G1
        putBits(64, 7); putBits(64, 7)   // B0, B1
        putBits(127, 7); putBits(127, 7) // A0, A1
        putBits(1, 1); putBits(1, 1)     // p0, p1
        putBits(0, 3)                    // texel 0 anchor index
        putBits(15, 4)                   // texel 1 index = 15 (endpoint 1)
        for (i in 2 until 16) putBits(0, 4)
        assertEquals(128, bitPos)

        val rgba = Bc7Decoder.decodeBc7(block, 4, 4)
        // Pixel 0: R=(127<<1|1)=255, G=(0<<1|1)=1, B=(64<<1|1)=129, A=255
        assertEquals(255, rgba[0].toInt() and 0xFF)
        assertEquals(1, rgba[1].toInt() and 0xFF)
        assertEquals(129, rgba[2].toInt() and 0xFF)
        assertEquals(255, rgba[3].toInt() and 0xFF)
        // Pixel 1: R=1, G=255, B=129, A=255
        assertEquals(1, rgba[4].toInt() and 0xFF)
        assertEquals(255, rgba[5].toInt() and 0xFF)
        assertEquals(129, rgba[6].toInt() and 0xFF)
        assertEquals(255, rgba[7].toInt() and 0xFF)

        // Invalid mode byte 0x00 -> transparent black
        val zeroRgba = Bc7Decoder.decodeBc7(ByteArray(16), 4, 4)
        assertTrue(zeroRgba.all { it.toInt() == 0 })

        // Wrap Mode 6 BC7 block in TEXV0005/TEXI0001/TEXB0004 (texFormat=12) and convert to ETC2
        val texOut = java.io.ByteArrayOutputStream()
        fun wi32(v: Int) {
            texOut.write(v and 0xFF); texOut.write((v ushr 8) and 0xFF)
            texOut.write((v ushr 16) and 0xFF); texOut.write((v ushr 24) and 0xFF)
        }
        texOut.write("TEXV0005".toByteArray(Charsets.US_ASCII)); texOut.write(0)
        texOut.write("TEXI0001".toByteArray(Charsets.US_ASCII)); texOut.write(0)
        wi32(12); wi32(0x2); wi32(4); wi32(4); wi32(4); wi32(4); wi32(-1)
        texOut.write("TEXB0004".toByteArray(Charsets.US_ASCII)); texOut.write(0)
        wi32(1); wi32(-1); wi32(0); wi32(1)
        wi32(4); wi32(4); wi32(0); wi32(block.size); wi32(block.size)
        texOut.write(block)
        val bc7Tex = texOut.toByteArray()

        assertTrue(12 in TexConverter.SUPPORTED_TEX_FORMATS)
        val converted = TexConverter.convertTexForMobile(bc7Tex, codec, maxSize = 2048, texCodec = "etc2")
        val parsed = TexConverter.parseTex(converted)
        assertEquals(5, parsed.texFormat)
        assertEquals(4, parsed.imageWidth)
        assertEquals(4, parsed.imageHeight)

        // Verify CompatibilityAnalyzer accepts BC7 tex inside an unpacked scene
        val wsDir = File.createTempFile("awp_bc7_ws_", "").apply { delete(); mkdirs() }
        try {
            File(wsDir, "project.json").writeText("""{"type":"scene","file":"scene.json","title":"BC7"}""")
            File(wsDir, "scene.json").writeText("""{"objects":[]}""")
            File(wsDir, "materials").mkdirs()
            File(wsDir, "materials/terrain_bc7.tex").writeBytes(bc7Tex)
            val analysis = CompatibilityAnalyzer.analyzeWorkshopDir(wsDir)
            assertEquals(Route.SCENE_SIMPLE, analysis.route)
        } finally {
            wsDir.deleteRecursively()
        }
    }
}
