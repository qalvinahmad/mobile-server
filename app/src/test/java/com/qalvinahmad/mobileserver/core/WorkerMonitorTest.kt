package com.qalvinahmad.mobileserver.core

import org.junit.Assert.assertEquals
import org.junit.Test

class WorkerMonitorTest {
    @Test
    fun `reads supervisorctl status`() {
        val states = WorkerMonitor.parse(
            listOf(
                "avps-queue                       RUNNING   pid 812, uptime 0:04:10",
                "avps-mailer-2                    FATAL     Exited too quickly (process log may have details)",
                "avps-idle                        STOPPED   Not started",
                "avps-new                         STARTING",
                "someone-elses                    RUNNING   pid 1, uptime 0:00:01",
                "unix:///run/supervisor.sock no such file",
            ),
        )
        assertEquals(setOf("queue", "mailer-2", "idle", "new"), states.keys)
        assertEquals(WorkerState(SvcStatus.RUNNING, "pid 812, uptime 0:04:10"), states["queue"])
        assertEquals(SvcStatus.ERROR, states["mailer-2"]?.status)
        assertEquals(SvcStatus.STOPPED, states["idle"]?.status)
        assertEquals(WorkerState(SvcStatus.STARTING, "starting"), states["new"])
    }
}
