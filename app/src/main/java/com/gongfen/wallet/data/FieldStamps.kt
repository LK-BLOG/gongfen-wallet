package com.gongfen.wallet.data

/**
 * 本地缓存（prefs / 快照）和它从哪个云端版本来的。
 *
 * 原来的坑：applyCatalog 一拉到云端目录就无条件写回 teamName / pointsName / coverImage。
 * 而管理员改完名字那一刻，云端目录还是旧的（异步上传、可能失败、也可能被别的设备覆盖过），
 * 于是重新拉一次就把新名字冲回旧名字 —— 你看到的"打开时从新名字变回旧名字"。
 *
 * 解法：给缓存记一个版本号，只有"云端这份比本地这份新"才允许覆盖。
 */
class Stamped<T>(val value: T, val version: Long)

/**
 * 单调递增的版本号。取 wall clock 但保证严格递增：同一毫秒连改两次也不会撞车。
 */
object MonoStamp {
    private var last = 0L

    @Synchronized
    fun next(): Long {
        val now = System.currentTimeMillis()
        last = if (now > last) now else last + 1
        return last
    }

    fun adopt(value: Long): Long {
        synchronized(this) {
            if (value > last) last = value
        }
        return value
    }
}

/**
 * 合并一个字段时用谁的值。
 *
 * @param local 本地现值
 * @param localVersion 本地值当初来自哪个云端版本；0 表示"本地改的、还没上云"
 * @param remote 云端值
 * @param remoteVersion 云端这份的版本
 * @param now 现在的时间（本地自己写的时候用）
 */
object MergeRules {
    /**
     * 三态：
     * - 云端没有值（空字符串）→ 永远用本地，绝不清空
     * - 远端版本比本地新 → 用远端
     * - 否则（本地更新 / 本地未同步 / 版本相同）→ 用本地
     */
    fun pick(local: String, localVersion: Long, remote: String, remoteVersion: Long): String {
        if (remote.isBlank()) return local
        if (remoteVersion > localVersion) return remote
        return local.ifBlank { remote }
    }

    /** 本地刚写了一个值，它的"来源版本"应该记成本地当前时间，这样旧云端覆盖不了它。 */
    fun localWriteStamp(): Long = MonoStamp.next()
}
