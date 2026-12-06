package io.kuryx.pulse.core

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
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
        partition: PartitionInfo
    ): Result<StagedImage> {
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
            var totalBytes = 0L

            resolver.openInputStream(uri)?.use { input ->
                FileOutputStream(stagedFile).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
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
            if (partition.sizeBytes > 0L && totalBytes > partition.sizeBytes) {
                stagedFile.delete()
                error("镜像大小 ${totalBytes} B 超过目标分区上限 ${partition.sizeBytes} B")
            }

            val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
            StagedImage(
                filePath = stagedFile.absolutePath,
                displayName = displayName,
                sizeBytes = totalBytes,
                sha256 = sha256
            )
        }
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
