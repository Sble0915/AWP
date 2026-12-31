package com.awp.mobile

import com.awp.mobile.steam.*
import com.github.luben.zstd.Zstd
import `in`.dragonbra.javasteam.enums.EDepotFileFlag
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesContentsystemSteamclient.CContentServerDirectory_ServerInfo
import `in`.dragonbra.javasteam.steam.cdn.Server
import `in`.dragonbra.javasteam.types.FileData
import `in`.dragonbra.javasteam.util.Utils
import `in`.dragonbra.javasteam.util.crypto.CryptoHelper
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.Security
import java.util.EnumSet
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class Stage2SteamLogicTest {
    @Test
    fun testWorkshopUrlParser() {
        assertEquals(
            "1000000001",
            WorkshopUrlParser.extractWorkshopId("https://steamcommunity.com/sharedfiles/filedetails/?id=1000000001")
        )
        assertEquals(
            "1000000001",
            WorkshopUrlParser.extractWorkshopId("Check this out: https://steamcommunity.com/sharedfiles/filedetails/?id=1000000001&searchtext=sea")
        )
        assertEquals(
            "1000000002",
            WorkshopUrlParser.extractWorkshopId("steam://url/CommunityFilePage/1000000002")
        )
        assertEquals(
            "1000000003",
            WorkshopUrlParser.extractWorkshopId(" 1000000003 ")
        )
        assertNull(WorkshopUrlParser.extractWorkshopId("12345"))
        assertNull(WorkshopUrlParser.extractWorkshopId("911"))
        assertNull(WorkshopUrlParser.extractWorkshopId("no workshop id here"))
        assertNull(WorkshopUrlParser.extractWorkshopId(""))
    }

    @Test
    fun testJavaSteamAndBouncyCastleCryptoRoundTrip() {
        val cfg = SteamBridge.createDefaultConfig()
        assertNotNull(cfg)
        assertTrue(cfg.isAllowDirectoryFetch)

        val bcProvider = Security.getProvider("BC")
        assertNotNull("BouncyCastle provider 'BC' must be registered", bcProvider)
        assertEquals("org.bouncycastle.jce.provider.BouncyCastleProvider", bcProvider.javaClass.name)

        val key = ByteArray(32) { (it + 1).toByte() }
        val plain = "AWP-Steam-Crypto-Check".toByteArray(Charsets.UTF_8)
        val encrypted = CryptoHelper.symmetricEncrypt(plain, key)
        val decrypted = CryptoHelper.symmetricDecrypt(encrypted, key)
        assertArrayEquals(plain, decrypted)
    }

    @Test
    fun testVzstdChunkDecryption() {
        // Ensure SteamBridge static block registers BC provider
        assertNotNull(SteamBridge.createDefaultConfig())

        val plain = ByteArray(4096) { i -> ((i * 31 + 17) and 0xFF).toByte() }
        val compressed = Zstd.compress(plain)

        // Wrap payload in Valve VSZa header (8B) + payload + footer (15B)
        val vzstd = ByteArray(8 + compressed.size + 15)
        val buf = ByteBuffer.wrap(vzstd).order(ByteOrder.LITTLE_ENDIAN)
        buf.put('V'.code.toByte())
        buf.put('S'.code.toByte())
        buf.put('Z'.code.toByte())
        buf.put('a'.code.toByte())
        buf.putInt(0) // crc32 placeholder (verified by Adler32 on output)
        buf.put(compressed)
        buf.putInt(0) // footer crc32 placeholder
        buf.putInt(plain.size) // uncompressed length at ^11
        buf.putInt(0) // unknown(4)
        buf.put('z'.code.toByte())
        buf.put('s'.code.toByte())
        buf.put('v'.code.toByte())

        // Encrypt using Steam chunk format: AES-ECB(IV) + AES-CBC-PKCS7(payload)
        val depotKey = ByteArray(32) { (it * 7 + 3).toByte() }
        val iv = ByteArray(16) { (it * 11 + 5).toByte() }
        val keySpec = SecretKeySpec(depotKey, "AES")

        val ecb = Cipher.getInstance("AES/ECB/NoPadding", "BC")
        ecb.init(Cipher.ENCRYPT_MODE, keySpec)
        val encryptedIv = ecb.doFinal(iv)

        val cbc = Cipher.getInstance("AES/CBC/PKCS7Padding", "BC")
        cbc.init(Cipher.ENCRYPT_MODE, keySpec, IvParameterSpec(iv))
        val encryptedPayload = cbc.doFinal(vzstd)

        val packet = encryptedIv + encryptedPayload
        val dest = ByteArray(plain.size)
        val expectedAdler = Utils.adlerHash(plain)

        val written = SteamBridge.decryptAndDecompressChunk(packet, depotKey, dest, plain.size, expectedAdler)
        assertEquals(plain.size, written)
        assertArrayEquals(plain, dest)
    }

    @Test
    fun testMultiFilterUrlAndAiExclusion() {
        val everyoneFlt = WorkshopFilter(
            includeScene = true,
            includeVideo = false,
            includeEveryone = true,
            includeQuestionable = false,
            includeMature = false,
            resolution = "3840 x 2160",
            animeFilter = AnimeFilter.ONLY,
            excludeAi = true,
        )
        val urlEveryone = WorkshopBrowser.buildBrowseUrl(WorkshopSort.TRENDING, everyoneFlt, "rain", 1)
        assertTrue(urlEveryone.contains("browsesort=textsearch"))
        assertTrue(urlEveryone.contains("searchtext=rain"))
        val urlBrowseNoSearch = WorkshopBrowser.buildBrowseUrl(WorkshopSort.TRENDING, everyoneFlt, "", 1)
        assertTrue(urlBrowseNoSearch.contains("browsesort=trend"))
        assertTrue(urlEveryone.contains("requiredtags%5B%5D=Wallpaper"))
        assertTrue(urlEveryone.contains("requiredtags%5B%5D=Scene"))
        assertTrue(urlEveryone.contains("requiredtags%5B%5D=Anime"))
        assertTrue(urlEveryone.contains("requiredtags%5B%5D=3840+x+2160"))
        assertTrue(urlEveryone.contains("excludedtags%5B%5D=Video"))
        assertTrue(urlEveryone.contains("excludedtags%5B%5D=Mature"))
        assertTrue(urlEveryone.contains("excludedtags%5B%5D=Questionable"))
        assertTrue(urlEveryone.contains("excludedtags%5B%5D=Web"))

        val urlExcludeAnime = WorkshopBrowser.buildBrowseUrl(
            WorkshopSort.TRENDING,
            everyoneFlt.copy(animeFilter = AnimeFilter.EXCLUDE),
            "rain",
            1
        )
        assertTrue(urlExcludeAnime.contains("excludedtags%5B%5D=Anime"))
        assertFalse(urlExcludeAnime.contains("requiredtags%5B%5D=Anime"))

        val urlAllAnime = WorkshopBrowser.buildBrowseUrl(
            WorkshopSort.TRENDING,
            everyoneFlt.copy(animeFilter = AnimeFilter.ALL),
            "rain",
            1
        )
        assertFalse(urlAllAnime.contains("excludedtags%5B%5D=Anime"))
        assertFalse(urlAllAnime.contains("requiredtags%5B%5D=Anime"))

        // Q only
        val urlQOnly = WorkshopBrowser.buildBrowseUrl(
            WorkshopSort.TRENDING,
            everyoneFlt.copy(includeEveryone = false, includeQuestionable = true, includeMature = false),
            "rain",
            1
        )
        assertTrue(urlQOnly.contains("requiredtags%5B%5D=Questionable"))
        assertTrue(urlQOnly.contains("excludedtags%5B%5D=Everyone"))
        assertTrue(urlQOnly.contains("excludedtags%5B%5D=Mature"))

        // M only
        val urlMOnly = WorkshopBrowser.buildBrowseUrl(
            WorkshopSort.TRENDING,
            everyoneFlt.copy(includeEveryone = false, includeQuestionable = false, includeMature = true),
            "rain",
            1
        )
        assertTrue(urlMOnly.contains("requiredtags%5B%5D=Mature"))
        assertTrue(urlMOnly.contains("excludedtags%5B%5D=Everyone"))
        assertTrue(urlMOnly.contains("excludedtags%5B%5D=Questionable"))

        // E + M (exclude Q only)
        val urlEPlusM = WorkshopBrowser.buildBrowseUrl(
            WorkshopSort.TRENDING,
            everyoneFlt.copy(includeEveryone = true, includeQuestionable = false, includeMature = true),
            "rain",
            1
        )
        assertTrue(urlEPlusM.contains("excludedtags%5B%5D=Questionable"))
        assertFalse(urlEPlusM.contains("excludedtags%5B%5D=Everyone"))
        assertFalse(urlEPlusM.contains("excludedtags%5B%5D=Mature"))

        // Q + M (exclude E only)
        val urlQPlusM = WorkshopBrowser.buildBrowseUrl(
            WorkshopSort.TRENDING,
            everyoneFlt.copy(includeEveryone = false, includeQuestionable = true, includeMature = true),
            "rain",
            1
        )
        assertTrue(urlQPlusM.contains("excludedtags%5B%5D=Everyone"))
        assertFalse(urlQPlusM.contains("excludedtags%5B%5D=Questionable"))
        assertFalse(urlQPlusM.contains("excludedtags%5B%5D=Mature"))

        val animeScene = WorkshopItem(
            id = "1",
            title = "Anime Sea",
            previewUrl = "https://example.com/1.gif",
            fileSize = 1000,
            subscriptions = 10,
            tags = listOf("Scene", "Anime", "3840 x 2160", "Everyone"),
            shortDescription = "Hand-painted ocean scene",
            fileType = "Scene",
        )
        val nonAnimeScene = animeScene.copy(
            id = "6",
            title = "Mountain Lake",
            tags = listOf("Scene", "Landscape", "3840 x 2160", "Everyone"),
        )
        val otherItem = animeScene.copy(
            id = "7",
            title = "Unknown Type",
            fileType = "Other",
            tags = listOf("Wallpaper", "Anime", "3840 x 2160", "Everyone"),
        )
        val questionableItem = animeScene.copy(id = "2", tags = listOf("Scene", "Anime", "3840 x 2160", "Questionable"))
        val matureItem = animeScene.copy(id = "3", tags = listOf("Scene", "Anime", "3840 x 2160", "Mature"))
        val aiItem = animeScene.copy(id = "4", title = "Sunset Girl [AI Generated]", shortDescription = "Made with Midjourney")
        val videoItem = animeScene.copy(id = "5", fileType = "Video", tags = listOf("Video", "Anime", "3840 x 2160", "Everyone"))

        assertTrue(WorkshopBrowser.isLikelyAiGenerated(aiItem))
        assertFalse(WorkshopBrowser.isLikelyAiGenerated(animeScene))

        val all = listOf(animeScene, questionableItem, matureItem, aiItem, videoItem, nonAnimeScene, otherItem)
        // E only + Anime ONLY + Scene + Exclude AI
        assertEquals(listOf("1"), WorkshopBrowser.applyClientFilters(all, everyoneFlt).map { it.id })
        // EXCLUDE Anime + E only + Scene + Exclude AI
        assertEquals(
            listOf("6"),
            WorkshopBrowser.applyClientFilters(all, everyoneFlt.copy(animeFilter = AnimeFilter.EXCLUDE)).map { it.id }
        )
        // ALL Anime + E only + Scene + Exclude AI
        assertEquals(
            listOf("1", "6"),
            WorkshopBrowser.applyClientFilters(all, everyoneFlt.copy(animeFilter = AnimeFilter.ALL)).map { it.id }
        )
        // Q only
        assertEquals(
            listOf("2"),
            WorkshopBrowser.applyClientFilters(
                all,
                everyoneFlt.copy(includeEveryone = false, includeQuestionable = true, includeMature = false)
            ).map { it.id }
        )
        // M only
        assertEquals(
            listOf("3"),
            WorkshopBrowser.applyClientFilters(
                all,
                everyoneFlt.copy(includeEveryone = false, includeQuestionable = false, includeMature = true)
            ).map { it.id }
        )
        // E + M (excludes Q)
        assertEquals(
            listOf("1", "3"),
            WorkshopBrowser.applyClientFilters(
                all,
                everyoneFlt.copy(includeEveryone = true, includeQuestionable = false, includeMature = true)
            ).map { it.id }
        )
        // Q + M (excludes E)
        assertEquals(
            listOf("2", "3"),
            WorkshopBrowser.applyClientFilters(
                all,
                everyoneFlt.copy(includeEveryone = false, includeQuestionable = true, includeMature = true)
            ).map { it.id }
        )
        // None selected
        assertEquals(
            emptyList<String>(),
            WorkshopBrowser.applyClientFilters(
                all,
                everyoneFlt.copy(includeEveryone = false, includeQuestionable = false, includeMature = false)
            ).map { it.id }
        )
        // All selected
        assertEquals(
            7,
            WorkshopBrowser.applyClientFilters(
                all,
                everyoneFlt.copy(
                    includeEveryone = true,
                    includeQuestionable = true,
                    includeMature = true,
                    animeFilter = AnimeFilter.ALL,
                    excludeAi = false,
                    includeVideo = true
                )
            ).size
        )
    }

    @Test
    fun testHttpSteamAuthRsaKeyFetch() {
        val http = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
        val rsa = try {
            SteamBridge.fetchRsaPublicKeyViaHttp(http, "test")
        } catch (_: Exception) {
            return // gracefully skip in offline environments
        }
        assertNotNull(rsa)
        assertTrue("Expected non-empty hex modulus", rsa.publickeyMod.isNotBlank())
        assertTrue("Expected non-empty hex exponent", rsa.publickeyExp.isNotBlank())
        assertTrue("Expected positive encryption timestamp", rsa.timestamp > 0L)
    }

    @Test
    fun testWorkshopBrowserLiveQueries() {
        val fltOnlyAnime = WorkshopFilter(
            includeScene = true,
            includeVideo = false,
            includeEveryone = true,
            includeQuestionable = false,
            includeMature = false,
            resolution = "3840 x 2160",
            animeFilter = AnimeFilter.ONLY,
        )
        val animeItems = try {
            WorkshopBrowser.browse(sort = WorkshopSort.TRENDING, filter = fltOnlyAnime, page = 1)
        } catch (_: Exception) {
            return
        }
        assertTrue("Expected non-empty multi-filtered list", animeItems.isNotEmpty())
        assertTrue(animeItems.all { it.fileType == "Scene" })
        assertTrue(animeItems.all { it.tags.any { t -> t.equals("Anime", true) } })
        assertTrue(animeItems.none { it.tags.any { t -> t.equals("Mature", true) || t.equals("Questionable", true) || t.equals("Web", true) } })

        val sampleId = animeItems.first().id
        val item = try {
            WorkshopBrowser.fetchDetails(sampleId)
        } catch (_: Exception) {
            return
        }
        assertNotNull(item)
        assertEquals(sampleId, item!!.id)
        assertTrue(item.title.isNotBlank())

        val fltExcludeAnime = WorkshopFilter(
            includeScene = true,
            includeVideo = true,
            includeEveryone = true,
            includeQuestionable = false,
            includeMature = false,
            animeFilter = AnimeFilter.EXCLUDE,
        )
        val nonAnimeItems = try {
            WorkshopBrowser.browse(sort = WorkshopSort.TRENDING, filter = fltExcludeAnime, page = 1)
        } catch (_: Exception) {
            return
        }
        assertTrue("Expected non-empty non-Anime list", nonAnimeItems.isNotEmpty())
        assertTrue(
            "Expected zero Anime-tagged items when AnimeFilter.EXCLUDE is active",
            nonAnimeItems.none { it.tags.any { t -> t.equals("Anime", true) } }
        )

        val fltQOnly = WorkshopFilter(
            includeScene = true,
            includeVideo = true,
            includeEveryone = false,
            includeQuestionable = true,
            includeMature = false,
        )
        val qItems = try {
            WorkshopBrowser.browse(sort = WorkshopSort.TRENDING, filter = fltQOnly, page = 1)
        } catch (_: Exception) {
            return
        }
        assertTrue("Expected non-empty Questionable-only list", qItems.isNotEmpty())
        assertTrue(qItems.all { it.tags.any { t -> t.equals("Questionable", true) } })
        assertTrue(qItems.none { it.tags.any { t -> t.equals("Everyone", true) || t.equals("Mature", true) } })
    }

    @Test
    fun testSelectEligibleHttpsServersFilteringAndOrdering() {
        val raw = listOf(
            CContentServerDirectory_ServerInfo.newBuilder()
                .setType("CDN")
                .setHost("alibaba.cdn.steampipe.steamcontent.com")
                .setVhost("alibaba.cdn.steampipe.steamcontent.com")
                .setHttpsSupport("unavailable")
                .setWeightedLoad(10f)
                .build(),
            CContentServerDirectory_ServerInfo.newBuilder()
                .setType("CDN")
                .setHost("edgenext.cdn.steampipe.steamcontent.com")
                .setVhost("edgenext.cdn.steampipe.steamcontent.com")
                .setHttpsSupport("unavailable")
                .setWeightedLoad(20f)
                .build(),
            CContentServerDirectory_ServerInfo.newBuilder()
                .setType("CDN")
                .setHost("china.cdn.steamcontent.com")
                .setVhost("china.cdn.steamcontent.com")
                .setHttpsSupport("mandatory")
                .setSteamChinaOnly(true)
                .setWeightedLoad(30f)
                .build(),
            CContentServerDirectory_ServerInfo.newBuilder()
                .setType("CDN")
                .setHost("proxy.steamcontent.com")
                .setVhost("proxy.steamcontent.com")
                .setHttpsSupport("mandatory")
                .setUseAsProxy(true)
                .setWeightedLoad(40f)
                .build(),
            CContentServerDirectory_ServerInfo.newBuilder()
                .setType("SteamCache")
                .setHost("restricted.steamcontent.com")
                .setVhost("restricted.steamcontent.com")
                .setHttpsSupport("mandatory")
                .addAllowedAppIds(730)
                .setWeightedLoad(50f)
                .build(),
            CContentServerDirectory_ServerInfo.newBuilder()
                .setType("SteamCache")
                .setHost("cache1-hkg1.steamcontent.com")
                .setVhost("cache1-hkg1.steamcontent.com")
                .setHttpsSupport("mandatory")
                .addAllowedAppIds(SteamBridge.WALLPAPER_ENGINE_APP_ID)
                .setLoad(40)
                .setWeightedLoad(250f)
                .build(),
            CContentServerDirectory_ServerInfo.newBuilder()
                .setType("CDN")
                .setHost("fastly.cdn.steampipe.steamcontent.com")
                .setVhost("fastly.cdn.steampipe.steamcontent.com")
                .setHttpsSupport("optional")
                .setLoad(20)
                .setWeightedLoad(100f)
                .build(),
        )

        val eligible = SteamBridge.selectEligibleHttpsServers(raw, SteamBridge.WALLPAPER_ENGINE_APP_ID)
        assertEquals(2, eligible.size)
        assertEquals("fastly.cdn.steampipe.steamcontent.com", eligible[0].host)
        assertEquals("cache1-hkg1.steamcontent.com", eligible[1].host)
        eligible.forEach { srv ->
            assertEquals(Server.ConnectionProtocol.HTTPS, srv.protocol)
            assertEquals(443, srv.port)
            assertFalse(srv.steamChinaOnly)
            assertFalse(srv.useAsProxy)
        }
    }

    @Test
    fun testDirectoryEntryFlagDetection() {
        val dirFd = FileData(
            "assets",
            ByteArray(0),
            mutableListOf(),
            EnumSet.of(EDepotFileFlag.Directory),
            0L,
            ByteArray(0),
            "",
            false,
        )
        assertTrue(SteamBridge.isDirectoryEntry(dirFd))

        val fileFd = FileData(
            "assets/sprite.png",
            ByteArray(0),
            mutableListOf(),
            EnumSet.noneOf(EDepotFileFlag::class.java),
            0L,
            ByteArray(0),
            "",
            false,
        )
        assertFalse(SteamBridge.isDirectoryEntry(fileFd))

        val slashDirFd = FileData(
            "assets/",
            ByteArray(0),
            mutableListOf(),
            EnumSet.noneOf(EDepotFileFlag::class.java),
            0L,
            ByteArray(0),
            "",
            false,
        )
        assertTrue(SteamBridge.isDirectoryEntry(slashDirFd))
    }

    @Test
    fun testExtractWorkshopIdsPrefersJsonOverDescriptionLinks() {
        val sampleHtml = """
            <script>
            var data = "{\"description\":\"Reference: https://steamcommunity.com/sharedfiles/filedetails/?id=1000000009\",\"results\":[{\"publishedfileid\":\"1000000004\"},{\"publishedfileid\":\"1000000005\"},{\"publishedfileid\":\"1000000006\"}]}";
            </script>
        """.trimIndent()
        val ids = WorkshopBrowser.extractWorkshopIdsFromHtml(sampleHtml)
        assertEquals(listOf("1000000004", "1000000005", "1000000006"), ids)
        assertFalse("Description URL must not pollute results", "1000000009" in ids)

        val blocked = WorkshopBrowser.extractWorkshopIdsFromHtml(sampleHtml, blockedIds = setOf("1000000005"))
        assertEquals(listOf("1000000004", "1000000006"), blocked)
    }
}
