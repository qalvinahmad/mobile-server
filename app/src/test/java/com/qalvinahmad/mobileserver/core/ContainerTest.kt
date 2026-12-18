package com.qalvinahmad.mobileserver.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ContainerTest {

    @Test
    fun `image names resolve like Docker's`() {
        assertEquals(ImageRef("registry-1.docker.io", "library/nginx", "latest"), ImageRef.parse("nginx"))
        assertEquals(ImageRef("registry-1.docker.io", "bitnami/redis", "7.2"), ImageRef.parse("docker.io/bitnami/redis:7.2"))
        assertEquals(ImageRef("ghcr.io", "a/b/c", "v1"), ImageRef.parse("ghcr.io/a/b/c:v1"))
        assertEquals(ImageRef("my.host:5000", "app", "latest"), ImageRef.parse("my.host:5000/app"))
        val digest = "sha256:" + "a".repeat(64)
        assertEquals(ImageRef("ghcr.io", "a/b", digest), ImageRef.parse("ghcr.io/a/b:tag@$digest"))
        for (bad in listOf("", "Nginx", "a b", "a/../b", "evil@host/x", "x.io/a?b", "nginx:")) assertNull(bad, ImageRef.parse(bad))
    }

    @Test
    fun `image config keeps tcp ports, volumes and commands`() {
        val config = ImageConfig.parse(
            """{"config":{"Cmd":["redis-server"],"Entrypoint":null,"Env":["A=b=c"],
               "ExposedPorts":{"6379/tcp":{},"53/udp":{},"80":{}},"Volumes":{"/data":{}}}}""",
        )
        assertEquals(listOf(80, 6379), config.ports)
        assertEquals(listOf("/data"), config.volumes)
        assertEquals(emptyList<String>(), config.entrypoint)
        assertEquals("/", config.workdir)
    }

    @Test
    fun `commands split on spaces outside quotes`() {
        assertEquals(listOf("nginx", "-g", "daemon off;", ""), ContainerManager.splitCommand("nginx  -g 'daemon off;' \"\""))
        assertEquals(emptyList<String>(), ContainerManager.splitCommand("  "))
        assertNull(ContainerManager.splitCommand("echo 'open"))
    }

    @Test
    fun `only folders below root can be shared`() {
        assertEquals("/root/site" to "/srv", ContainerManager.mount("/root/site/:/srv"))
        for (bad in listOf("/etc:/etc", "/root/../etc:/x", "/root/a", "/root/a:/", "/root:/x", "/root/.avps/backend:/x", "/root/a:/b:/c")) {
            assertNull(bad, ContainerManager.mount(bad))
        }
    }
}
