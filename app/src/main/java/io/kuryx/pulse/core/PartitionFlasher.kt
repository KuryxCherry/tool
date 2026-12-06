package io.kuryx.pulse.core

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

sealed class FlashOpResult {
    data class Success(val message: String, val sha256: String = "") : FlashOpResult()
    data class Failure(val error: String) : FlashOpResult()
}

object PartitionFlasher {

    private val commonPartitionBases = setOf(
        "boot",
        "init_boot",
        "vendor_boot",
        "dtbo",
        "recovery",
        "vbmeta",
        "vbmeta_system",
        "vendor_kernel_boot"
    )

    private val recoveryAliases = listOf("twrp", "orangefox", "ofox", "pbrp", "shrp")

    private data class HeaderAnalysis(
        val typeLabel: String,
        val isSparse: Boolean,
        val primaryBase: String?,
        val candidates: List<String>
    )

    fun inspectDevice(): Pair<DeviceFlashInfo, List<PartitionInfo>> {
        val script = """
            echo "MODEL=$(getprop ro.product.model)"
            echo "REL=$(getprop ro.build.version.release)"
            echo "SDK=$(getprop ro.build.version.sdk)"
            echo "KERNEL=$(uname -r)"
            echo "SLOT=$(getprop ro.boot.slot_suffix)"
            for p in /dev/block/by-name/*; do
              [ -e "${'$'}p" ] || continue
              NAME=${'$'}{p##*/}
              TARGET=$(readlink -f "${'$'}p" 2>/dev/null || echo "${'$'}p")
              SIZE=$(blockdev --getsize64 "${'$'}p" 2>/dev/null || echo "0")
              echo "PART=${'$'}NAME|${'$'}TARGET|${'$'}SIZE"
            done
        """.trimIndent()

        val result = RootPipe.runOnce(script, timeoutMs = 15_000L)
        if (!result.isSuccess && result.stdout.isBlank()) {
            return DeviceFlashInfo() to emptyList()
        }

        var model = ""
        var release = ""
        var sdk = 0
        var kernel = ""
        var slot = ""
        val partitions = ArrayList<PartitionInfo>()

        for (line in result.stdout.lines()) {
            when {
                line.startsWith("MODEL=") -> model = line.removePrefix("MODEL=").trim()
                line.startsWith("REL=") -> release = line.removePrefix("REL=").trim()
                line.startsWith("SDK=") -> sdk = line.removePrefix("SDK=").trim().toIntOrNull() ?: 0
                line.startsWith("KERNEL=") -> kernel = line.removePrefix("KERNEL=").trim()
                line.startsWith("SLOT=") -> slot = line.removePrefix("SLOT=").trim()
                line.startsWith("PART=") -> {
                    val parts = line.removePrefix("PART=").split("|")
                    if (parts.size == 3) {
                        val name = parts[0].trim()
                        if (!RootPipe.isValidPartitionName(name)) continue
                        val target = parts[1].trim()
                        val size = parts[2].trim().toLongOrNull() ?: 0L
                        val partSlot = when {
                            name.endsWith("_a") -> "_a"
                            name.endsWith("_b") -> "_b"
                            else -> ""
                        }
                        val baseName = if (partSlot.isNotEmpty()) {
                            name.removeSuffix(partSlot)
                        } else {
                            name
                        }
                        partitions.add(
                            PartitionInfo(
                                name = name,
                                baseName = baseName,
                                slot = partSlot,
                                blockPath = target,
                                sizeBytes = size,
                                isCommonSafe = baseName in commonPartitionBases
                            )
                        )
                    }
                }
            }
        }

        val isAb = slot == "_a" || slot == "_b" || partitions.any { it.slot.isNotEmpty() }
        val sorted = partitions.sortedWith(
            compareByDescending<PartitionInfo> { it.isCommonSafe }.thenBy { it.name }
        )
        return DeviceFlashInfo(
            model = model,
            androidRelease = release,
            sdkInt = sdk,
            kernelVersion = kernel,
            activeSlot = slot,
            isAbDevice = isAb
        ) to sorted
    }

    fun stageAndInspectImage(
        context: Context,
        uri: Uri,
        partitions: List<PartitionInfo>,
        activeSlot: String
    ): Result<ImageInspection> {
        return runCatching {
            val resolver = context.contentResolver
            var displayName = "image.img"
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        displayName = c.getString(idx) ?: displayName
                    }
                }
            }

            val stagedFile = File(context.cacheDir, "staged_${System.currentTimeMillis()}.img")
            val digest = MessageDigest.getInstance("SHA-256")
            val headerBuf = ByteArray(4096)
            var headerLen = 0
            var totalBytes = 0L

            resolver.openInputStream(uri)?.use { input ->
                FileOutputStream(stagedFile).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        if (headerLen < headerBuf.size) {
                            val toCopy = minOf(read, headerBuf.size - headerLen)
                            System.arraycopy(buffer, 0, headerBuf, headerLen, toCopy)
                            headerLen += toCopy
                        }
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        totalBytes += read
                    }
                    output.flush()
                }
            } ?: error("无法读取所选镜像文件")

            if (totalBytes <= 0L) {
                stagedFile.delete()
                error("镜像文件为空")
            }

            val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
            val staged = StagedImage(
                filePath = stagedFile.absolutePath,
                displayName = displayName,
                sizeBytes = totalBytes,
                sha256 = sha256
            )

            val header = headerBuf.copyOf(headerLen)
            val headerInfo = analyzeHeader(header)
            if (headerInfo.isSparse) {
                return@runCatching ImageInspection(
                    staged = staged,
                    detectedTypeLabel = headerInfo.typeLabel,
                    isSparseImage = true,
                    suggestedBaseName = null,
                    suggestedSlot = null,
                    confidence = ImageMatchConfidence.MANUAL,
                    candidateBaseNames = emptyList()
                )
            }

            val baseSet = partitions.map { it.baseName }.filter { it.isNotBlank() }.toSet()
            val (nameBase, nameSlot) = matchFilename(displayName, baseSet)

            val headerBase = headerInfo.primaryBase
            val (finalBase, confidence) = when {
                nameBase == "recovery" && headerBase == "boot" -> {
                    "recovery" to ImageMatchConfidence.HEADER_AND_NAME
                }
                nameBase == "vbmeta_system" && headerBase == "vbmeta" -> {
                    "vbmeta_system" to ImageMatchConfidence.HEADER_AND_NAME
                }
                headerBase != null && nameBase != null && headerBase.equals(nameBase, ignoreCase = true) -> {
                    headerBase to ImageMatchConfidence.HEADER_AND_NAME
                }
                headerBase != null && (baseSet.isEmpty() || headerBase in baseSet) -> {
                    headerBase to ImageMatchConfidence.HEADER
                }
                nameBase != null -> {
                    nameBase to ImageMatchConfidence.FILENAME
                }
                else -> null to ImageMatchConfidence.MANUAL
            }

            val finalSlot = nameSlot ?: activeSlot.takeIf { it == "_a" || it == "_b" }
            val candidates = LinkedHashSet<String>().apply {
                finalBase?.let { add(it) }
                addAll(headerInfo.candidates)
                nameBase?.let { add(it) }
            }.filter { baseSet.isEmpty() || it in baseSet }

            ImageInspection(
                staged = staged,
                detectedTypeLabel = headerInfo.typeLabel,
                isSparseImage = false,
                suggestedBaseName = finalBase,
                suggestedSlot = finalSlot,
                confidence = confidence,
                candidateBaseNames = candidates
            )
        }
    }

    fun resolveSuggestedPartition(
        inspection: ImageInspection,
        partitions: List<PartitionInfo>,
        activeSlot: String
    ): PartitionInfo? {
        if (inspection.isSparseImage || partitions.isEmpty()) return null
        val base = inspection.suggestedBaseName ?: return null
        val preferredSlot = inspection.suggestedSlot ?: activeSlot
        return partitions.firstOrNull {
            it.baseName.equals(base, ignoreCase = true) && it.slot == preferredSlot
        } ?: partitions.firstOrNull {
            it.baseName.equals(base, ignoreCase = true) && it.slot == activeSlot
        } ?: partitions.firstOrNull {
            it.baseName.equals(base, ignoreCase = true)
        }
    }

    private fun analyzeHeader(header: ByteArray): HeaderAnalysis {
        if (header.size >= 4 && readUint32Le(header, 0) == 0xED26FF3AL) {
            return HeaderAnalysis(
                typeLabel = "Android Sparse 稀疏镜像",
                isSparse = true,
                primaryBase = null,
                candidates = emptyList()
            )
        }

        if (header.size >= 44 && matchesAscii(header, 0, "ANDROID!")) {
            val kernelSize = readUint32Le(header, 8)
            val ramdiskSizeV3 = readUint32Le(header, 12)
            val headerVersion = readUint32Le(header, 40)
            return when {
                headerVersion in 3L..4L && kernelSize == 0L && ramdiskSizeV3 > 0L -> {
                    HeaderAnalysis(
                        typeLabel = "Android Boot v$headerVersion · Init Ramdisk",
                        isSparse = false,
                        primaryBase = "init_boot",
                        candidates = listOf("init_boot", "boot")
                    )
                }
                headerVersion in 3L..4L && kernelSize > 0L -> {
                    HeaderAnalysis(
                        typeLabel = "Android Boot v$headerVersion · Kernel",
                        isSparse = false,
                        primaryBase = "boot",
                        candidates = listOf("boot", "recovery")
                    )
                }
                else -> {
                    HeaderAnalysis(
                        typeLabel = "Android Boot v$headerVersion",
                        isSparse = false,
                        primaryBase = "boot",
                        candidates = listOf("boot", "recovery")
                    )
                }
            }
        }

        if (header.size >= 8 && matchesAscii(header, 0, "VNDRBOOT")) {
            return HeaderAnalysis(
                typeLabel = "Android Vendor Boot 镜像",
                isSparse = false,
                primaryBase = "vendor_boot",
                candidates = listOf("vendor_boot", "vendor_kernel_boot")
            )
        }

        if (header.size >= 4 && matchesBytes(header, 0, 0xD7, 0xB7, 0xAB, 0x1E)) {
            return HeaderAnalysis(
                typeLabel = "Android DTBO 设备树叠加层",
                isSparse = false,
                primaryBase = "dtbo",
                candidates = listOf("dtbo")
            )
        }

        if (header.size >= 4 && matchesAscii(header, 0, "AVB0")) {
            return HeaderAnalysis(
                typeLabel = "Android AVB VBMeta 校验镜像",
                isSparse = false,
                primaryBase = "vbmeta",
                candidates = listOf("vbmeta", "vbmeta_system")
            )
        }

        if (header.size >= 4 && matchesBytes(header, 0, 0x7F, 0x45, 0x4C, 0x46)) {
            return HeaderAnalysis(
                typeLabel = "ELF 固件镜像",
                isSparse = false,
                primaryBase = null,
                candidates = emptyList()
            )
        }

        if (header.size >= 4 && matchesBytes(header, 0, 0xD0, 0x0D, 0xFE, 0xED)) {
            return HeaderAnalysis(
                typeLabel = "FDT 设备树镜像",
                isSparse = false,
                primaryBase = "dtbo",
                candidates = listOf("dtbo")
            )
        }

        return HeaderAnalysis(
            typeLabel = "原始分区镜像",
            isSparse = false,
            primaryBase = null,
            candidates = emptyList()
        )
    }

    private fun matchFilename(
        displayName: String,
        deviceBaseNames: Set<String>
    ): Pair<String?, String?> {
        val stem = displayName
            .lowercase(Locale.US)
            .replace(Regex("\\.(img|bin|elf|mbn|raw)$"), "")

        val knownBases = if (deviceBaseNames.isNotEmpty()) {
            deviceBaseNames
        } else {
            commonPartitionBases
        }
        val sortedBases = knownBases.sortedByDescending { it.length }

        for (base in sortedBases) {
            val escaped = Regex.escape(base.lowercase(Locale.US))
            val pattern = Regex("(?:^|[^a-z0-9])$escaped(?:([_-])([ab]))?(?:$|[^a-z0-9])")
            val m = pattern.find(stem)
            if (m != null) {
                val slotChar = m.groupValues.getOrNull(2).orEmpty()
                val slot = if (slotChar == "a" || slotChar == "b") "_$slotChar" else extractFallbackSlot(stem)
                return base to slot
            }
        }

        if ("recovery" in knownBases && recoveryAliases.any { stem.contains(it) }) {
            return "recovery" to extractFallbackSlot(stem)
        }

        for (base in sortedBases) {
            if (base.length >= 4 && stem.contains(base.lowercase(Locale.US))) {
                return base to extractFallbackSlot(stem)
            }
        }

        return null to extractFallbackSlot(stem)
    }

    private fun extractFallbackSlot(stem: String): String? {
        val slotMatch = Regex("(?:[_-])([ab])(?:$|[_-])").find(stem) ?: return null
        val ch = slotMatch.groupValues.getOrNull(1)
        return if (ch == "a" || ch == "b") "_$ch" else null
    }

    private fun readUint32Le(buf: ByteArray, offset: Int): Long {
        if (offset + 4 > buf.size) return 0L
        return (buf[offset].toLong() and 0xFFL) or
            ((buf[offset + 1].toLong() and 0xFFL) shl 8) or
            ((buf[offset + 2].toLong() and 0xFFL) shl 16) or
            ((buf[offset + 3].toLong() and 0xFFL) shl 24)
    }

    private fun matchesAscii(buf: ByteArray, offset: Int, ascii: String): Boolean {
        if (offset + ascii.length > buf.size) return false
        for (i in ascii.indices) {
            if ((buf[offset + i].toInt() and 0xFF) != ascii[i].code) return false
        }
        return true
    }

    private fun matchesBytes(buf: ByteArray, offset: Int, vararg bytes: Int): Boolean {
        if (offset + bytes.size > buf.size) return false
        for (i in bytes.indices) {
            if ((buf[offset + i].toInt() and 0xFF) != bytes[i]) return false
        }
        return true
    }

    fun backupPartition(
        store: TelemetryStore,
        partition: PartitionInfo
    ): Result<BackupEntry> {
        return runCatching {
            require(RootPipe.isValidPartitionName(partition.name)) { "非法分区名称" }
            val byNamePath = "/dev/block/by-name/${partition.name}"
            val ts = System.currentTimeMillis()
            val fileName = "${partition.name}_$ts.img"
            val destFile = File(store.getBackupsDir(), fileName)

            val qByName = RootPipe.shellQuote(byNamePath)
            val qDest = RootPipe.shellQuote(destFile.absolutePath)
            val cmd = "dd if=$qByName of=$qDest bs=4M status=none && sync && chmod 600 $qDest"
            val res = RootPipe.runOnce(cmd, timeoutMs = 120_000L)
            if (!res.isSuccess || !destFile.exists() || destFile.length() <= 0L) {
                destFile.delete()
                error(res.stderr.ifBlank { "分区备份失败 (exit=${res.exitCode})" })
            }

            val sha = computeFileSha256(destFile)
            val entry = BackupEntry(
                id = UUID.randomUUID().toString().take(12),
                partitionName = partition.name,
                fileName = fileName,
                sizeBytes = destFile.length(),
                sha256 = sha,
                createdAtMs = ts
            )
            val updated = listOf(entry) + store.loadBackups()
            store.saveBackups(updated)
            entry
        }
    }

    fun flashImage(
        store: TelemetryStore,
        partition: PartitionInfo,
        staged: StagedImage,
        autoBackup: Boolean,
        onStep: (String) -> Unit
    ): FlashOpResult {
        val stagedFile = File(staged.filePath)
        try {
            if (!RootPipe.isValidPartitionName(partition.name)) {
                return FlashOpResult.Failure("非法分区名称: ${partition.name}")
            }
            if (!stagedFile.exists() || stagedFile.length() != staged.sizeBytes) {
                return FlashOpResult.Failure("暂存镜像文件不可用，请重新选择")
            }
            if (partition.sizeBytes > 0L && staged.sizeBytes > partition.sizeBytes) {
                return FlashOpResult.Failure("镜像大小超过分区容量")
            }

            if (autoBackup) {
                onStep("正在备份当前分区 ${partition.name}...")
                val backupRes = backupPartition(store, partition)
                if (backupRes.isFailure) {
                    return FlashOpResult.Failure(
                        "自动备份失败，已中止刷入: ${backupRes.exceptionOrNull()?.message}"
                    )
                }
            }

            val byNamePath = "/dev/block/by-name/${partition.name}"
            val qSrc = RootPipe.shellQuote(stagedFile.absolutePath)
            val qDst = RootPipe.shellQuote(byNamePath)

            onStep("正在写入 ${partition.name} (${staged.sizeBytes / 1024} KiB)...")
            val flashCmd = "dd if=$qSrc of=$qDst bs=4M conv=notrunc status=none && sync"
            val flashRes = RootPipe.runOnce(flashCmd, timeoutMs = 120_000L)
            if (!flashRes.isSuccess) {
                return FlashOpResult.Failure("写入分区失败: ${flashRes.stderr}")
            }

            onStep("正在回读并校验 SHA-256...")
            val verifyCmd = "dd if=$qDst bs=1M count=${staged.sizeBytes} iflag=count_bytes 2>/dev/null | sha256sum"
            val verifyRes = RootPipe.runOnce(verifyCmd, timeoutMs = 60_000L)
            if (!verifyRes.isSuccess) {
                return FlashOpResult.Failure("回读校验命令失败: ${verifyRes.stderr}")
            }

            val readBackSha = verifyRes.stdout.trim().split(Regex("\\s+")).firstOrNull().orEmpty()
            return if (readBackSha.equals(staged.sha256, ignoreCase = true)) {
                onStep("刷入并校验完成")
                FlashOpResult.Success(
                    message = "分区 ${partition.name} 刷入并校验通过",
                    sha256 = readBackSha
                )
            } else {
                FlashOpResult.Failure(
                    "回读 SHA-256 不匹配\n预期: ${staged.sha256}\n实际: $readBackSha"
                )
            }
        } catch (t: Throwable) {
            return FlashOpResult.Failure(t.message ?: "刷入过程发生未知错误")
        } finally {
            runCatching { stagedFile.delete() }
        }
    }

    fun restoreBackup(
        store: TelemetryStore,
        backup: BackupEntry,
        onStep: (String) -> Unit
    ): FlashOpResult {
        if (!RootPipe.isValidPartitionName(backup.partitionName)) {
            return FlashOpResult.Failure("非法分区名")
        }
        val file = File(store.getBackupsDir(), backup.fileName)
        if (!file.exists()) {
            return FlashOpResult.Failure("备份文件不存在")
        }
        val staged = StagedImage(
            filePath = file.absolutePath,
            displayName = backup.fileName,
            sizeBytes = file.length(),
            sha256 = backup.sha256
        )
        onStep("正在还原 ${backup.partitionName}...")
        val byNamePath = "/dev/block/by-name/${backup.partitionName}"
        val qSrc = RootPipe.shellQuote(file.absolutePath)
        val qDst = RootPipe.shellQuote(byNamePath)
        val writeRes = RootPipe.runOnce(
            "dd if=$qSrc of=$qDst bs=4M conv=notrunc status=none && sync",
            timeoutMs = 120_000L
        )
        if (!writeRes.isSuccess) {
            return FlashOpResult.Failure("还原失败: ${writeRes.stderr}")
        }
        onStep("正在回读校验 SHA-256...")
        val verifyRes = RootPipe.runOnce(
            "dd if=$qDst bs=1M count=${staged.sizeBytes} iflag=count_bytes 2>/dev/null | sha256sum",
            timeoutMs = 60_000L
        )
        val readSha = verifyRes.stdout.trim().split(Regex("\\s+")).firstOrNull().orEmpty()
        return if (readSha.equals(backup.sha256, ignoreCase = true)) {
            FlashOpResult.Success("分区 ${backup.partitionName} 已还原并校验通过", readSha)
        } else {
            FlashOpResult.Failure("还原后 SHA-256 校验不一致")
        }
    }

    fun exportBackupToUri(context: Context, store: TelemetryStore, backup: BackupEntry, destUri: Uri): Result<Unit> {
        return runCatching {
            val file = File(store.getBackupsDir(), backup.fileName)
            require(file.exists()) { "备份文件不存在" }
            context.contentResolver.openOutputStream(destUri)?.use { out ->
                FileInputStream(file).use { input ->
                    input.copyTo(out, bufferSize = 64 * 1024)
                }
            } ?: error("无法写入目标文件")
        }
    }

    fun deleteBackup(store: TelemetryStore, backup: BackupEntry) {
        runCatching { File(store.getBackupsDir(), backup.fileName).delete() }
        store.saveBackups(store.loadBackups().filterNot { it.id == backup.id })
    }

    fun reboot(mode: RebootMode): CommandResult {
        val cmd = if (mode.arg.isEmpty()) "svc power reboot || reboot" else "svc power reboot ${mode.arg} || reboot ${mode.arg}"
        return RootPipe.runOnce(cmd, timeoutMs = 10_000L)
    }

    private fun computeFileSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
