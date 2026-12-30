package com.matheus.darkui.pack

import android.content.Context
import android.graphics.Bitmap
import com.android.apksig.ApkVerifier
import com.matheus.darkui.model.AppIconItem
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream

class GeneratedPackBuilder(
    private val context: Context,
    private val signer: ApkSignerService = ApkSignerService()
) {
    companion object {
        const val MAX_ICONS = 1024
        private const val RESOURCE_TABLE = "resources.arsc"
        private const val MANIFEST = "AndroidManifest.xml"

        private val SLOT_REGEX = Regex("^res/.*/icon_(\\d{4})\\.png$")
        private val COVER_REGEX = Regex("^res/.*/pack_icon\\.png$")
        private val REPLACED_ASSETS = setOf(
            "assets/appfilter.xml",
            "assets/drawable.xml",
            "assets/icon_pack.xml"
        )
    }

    data class BuildResult(
        val apk: File,
        val iconCount: Int,
        val componentCount: Int
    )

    fun build(items: List<AppIconItem>): BuildResult {
        val generated = items.filter { it.generated != null }
        require(generated.isNotEmpty()) { "No generated icons available" }
        require(generated.size <= MAX_ICONS) {
            "DarkUI supports up to $MAX_ICONS icons per pack; found ${generated.size}"
        }

        val outDir = File(context.cacheDir, "generated-apks").apply { mkdirs() }
        val unsigned = File(outDir, "darkui-generated-unsigned.apk")
        val signed = File(outDir, "darkui-generated.apk")

        unsigned.delete()
        signed.delete()

        val generatedPngs = generated.map { item ->
            bitmapPng(requireNotNull(item.generated).bitmap)
        }

        val cover = bitmapPng(PackCover.draw(generated))

        context.assets.open("darkui-template.apk").use { templateStream ->
            ZipInputStream(templateStream.buffered()).use { zin ->
                AlignedZipWriter(unsigned.outputStream().buffered()).use { zip ->
                    var replacedSlots = 0
                    var hasCover = false
                    var entry = zin.nextEntry

                    while (entry != null) {
                        val name = entry.name
                        val bytes = zin.readBytes()
                        val index = SLOT_REGEX.matchEntire(name)?.groupValues?.get(1)?.toInt()

                        when {
                            name.startsWith("META-INF/") || name in REPLACED_ASSETS -> Unit
                            index != null && index < generatedPngs.size -> {
                                zip.write(name, generatedPngs[index], stored = false)
                                replacedSlots++
                            }
                            COVER_REGEX.matches(name) -> {
                                zip.write(name, cover, stored = false)
                                hasCover = true
                            }
                            name == MANIFEST ->
                                zip.write(name, BinaryManifest.clearTestOnly(bytes), stored = false)
                            else -> zip.write(
                                name,
                                bytes,
                                stored = entry.method == ZipEntry.STORED || name == RESOURCE_TABLE
                            )
                        }

                        zin.closeEntry()
                        entry = zin.nextEntry
                    }

                    check(replacedSlots == generatedPngs.size) {
                        "Template has $replacedSlots usable slots for ${generatedPngs.size} icons"
                    }

                    check(hasCover) { "Template has no pack icon" }

                    val drawables = PackMetadata.buildDrawableList(generated.size).toByteArray()
                    zip.write(
                        "assets/appfilter.xml",
                        PackMetadata.buildAppFilter(generated).toByteArray(),
                        stored = false
                    )
                    zip.write("assets/drawable.xml", drawables, stored = false)
                    zip.write("assets/icon_pack.xml", drawables, stored = false)
                }
            }
        }

        check(unsigned.isFile && unsigned.length() > 0L) {
            "Generated unsigned pack is empty"
        }

        signer.sign(unsigned, signed)
        unsigned.delete()

        check(signed.isFile && signed.length() > 0L) {
            "Signed icon pack was not created"
        }

        val verification = ApkVerifier.Builder(signed).build().verify()
        check(verification.isVerified) {
            "Generated icon pack signature verification failed: " +
                verification.errors.joinToString()
        }

        check(AlignedZipWriter.isMappable(signed, RESOURCE_TABLE)) {
            "Android would refuse this pack: $RESOURCE_TABLE is not aligned"
        }

        val components = generated.sumOf { it.app.components.size }

        return BuildResult(
            apk = signed,
            iconCount = generated.size,
            componentCount = components
        )
    }

    private fun bitmapPng(bitmap: Bitmap): ByteArray =
        ByteArrayOutputStream().use { out ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                "Could not encode generated icon"
            }
            out.toByteArray()
        }
}
