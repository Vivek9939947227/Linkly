package com.linkly.app.net

import android.content.Context
import android.os.Build
import android.os.PerformanceHintManager
import android.os.Process
import com.linkly.protocol.SpscRingBuffer
import java.util.concurrent.atomic.AtomicBoolean

class HotPathSenderThread(
    private val context: Context,
    private val ringBuffer: SpscRingBuffer,
    private val writePacket: (ByteArray, Int) -> Unit
) : Thread("LinklyHotPathSender") {

    private val running = AtomicBoolean(true)
    private val scratch = ByteArray(ringBuffer.slotSize)

    override fun run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY)
        val hintSession = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val mgr = context.getSystemService(PerformanceHintManager::class.java)
            mgr?.createHintSession(intArrayOf(Process.myTid()), 8_333_333L)
        } else null

        try {
            while (running.get()) {
                val len = ringBuffer.poll(scratch)
                if (len > 0) {
                    val t0 = System.nanoTime()
                    writePacket(scratch, len)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        hintSession?.reportActualWorkDuration(System.nanoTime() - t0)
                    }
                } else {
                    try {
                        sleep(0, 250_000)
                    } catch (_: InterruptedException) {
                        if (!running.get()) break
                    }
                }
            }
        } finally {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                hintSession?.close()
            }
        }
    }

    fun shutdown() {
        running.set(false)
        interrupt()
    }
}
