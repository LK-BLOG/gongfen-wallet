package com.gongfen.wallet

import com.gongfen.wallet.data.MergeRules
import com.gongfen.wallet.data.MonoStamp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 本地 / 云端字段合并规则。
 *
 * 这个测试锁死的是那个"刚打开 app 社区名从新名字变回旧名字"的 bug：
 * 云端目录是异步上传的，上传前云端还挂着旧名字，任何一次拉目录都会把本地新名字冲掉。
 */
class FieldMergeTest {

    // ---- MergeRules.pick ----

    @Test
    fun `云端版本更旧时保留本地新名字`() {
        // 本地在 t=2000 改的名，云端还是 t=1000 那份
        val picked = MergeRules.pick(
            local = "新名字",
            localVersion = 2000,
            remote = "旧名字",
            remoteVersion = 1000
        )
        assertEquals("新名字", picked)
    }

    @Test
    fun `云端确实更新时才用云端值`() {
        val picked = MergeRules.pick(
            local = "旧名字",
            localVersion = 1000,
            remote = "别处改的新名字",
            remoteVersion = 2000
        )
        assertEquals("别处改的新名字", picked)
    }

    @Test
    fun `云端为空永远不会把本地清空`() {
        val picked = MergeRules.pick(local = "山居工会", localVersion = 500, remote = "", remoteVersion = 9999)
        assertEquals("山居工会", picked)
    }

    @Test
    fun `本地为空才接受云端兜底`() {
        val picked = MergeRules.pick(local = "", localVersion = 0, remote = "云端名字", remoteVersion = 1)
        assertEquals("云端名字", picked)
    }

    @Test
    fun `版本相同按本地赢`() {
        val picked = MergeRules.pick(local = "本地", localVersion = 100, remote = "云端", remoteVersion = 100)
        assertEquals("本地", picked)
    }

    // ---- MonoStamp ----

    @Test
    fun `版本号严格单调递增`() {
        val a = MonoStamp.next()
        val b = MonoStamp.next()
        val c = MonoStamp.next()
        assertTrue("$a < $b < $c", a < b && b < c)
    }

    @Test
    fun `同一毫秒连改两次也不会撞版本`() {
        val stamps = (1..200).map { MonoStamp.next() }
        assertEquals("版本号不能重复", stamps.size, stamps.toSet().size)
        assertEquals("必须保持递增", stamps.sorted(), stamps)
    }

    @Test
    fun `adopt 会把时钟拉高到外部版本之上`() {
        MonoStamp.adopt(9_999_999_999L)
        assertTrue(MonoStamp.next() > 9_999_999_999L)
    }

    @Test
    fun `本地写入立刻生效，旧云端盖不掉`() {
        // 模拟：本地刚改名拿到 stamp，随后拉到一个更旧的云端目录
        val stamp = MergeRules.localWriteStamp()
        val cloudOld = stamp - 1000
        val picked = MergeRules.pick("改名后", stamp, "改名前的云端", cloudOld)
        assertEquals("改名后", picked)
    }

    @Test
    fun `乱序到达的多个云端版本最终收敛到最新`() {
        var local = "初始"
        var localVer = 0L
        // 三个云端版本乱序到达
        val payloads = listOf(
            Triple("v2", 2000L, "v2"),
            Triple("v3", 3000L, "v3"),
            Triple("v1", 1000L, "v1")
        )
        for ((name, ver, _) in payloads) {
            local = MergeRules.pick(local, localVer, name, ver)
            if (ver > localVer) localVer = ver
        }
        assertEquals("v3", local)
        assertEquals(3000L, localVer)
    }
}
